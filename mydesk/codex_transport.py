"""Codex app-server v2 transport. Only the authenticated MyDesk task owns its tools."""
import asyncio
import hashlib
import json
import re
from contextlib import asynccontextmanager, suppress

import aiohttp
from aiohttp import web

from .billing import METER
from .dsh_transport import ORIGINS, stream_model
from .public_timeline import PublicTimeline

LIMIT=32*1024*1024


def encode(value):
    return json.dumps(value,ensure_ascii=False,separators=(',',':'))


def catalog(tools):
    return [dict(s,type='function',name='desk_'+s['name']) for s in tools.schemas]


@asynccontextmanager
async def responses(path,cfg,meter,progress,router):
    """One local model relay per serialized turn. No key enters the Codex process."""
    account=METER.get()
    errors=[]
    calls=0
    async def relay(request):
        nonlocal calls
        if errors:return web.Response(status=503)
        usage=None
        try:
            body=await request.json()
            if body.get('model')!=cfg['model'] or 'input' not in body or not body.get('stream'):
                raise ValueError('Codex 模型请求与已选配置不一致')
            if calls>=64:raise ValueError('本阶段已达到 64 次模型调用上限')
            meter()
            calls+=1
            body['store']=False
            out=web.StreamResponse(headers={'Content-Type':'text/event-stream'})
            progress('Codex 正在分析' if calls==1 else 'Codex 正在处理','')
            try:
                async for raw,_ in stream_model(cfg,'openai',body,router):
                    item=json.loads(raw)
                    usage=(item.get('response') or {}).get('usage') or usage
                    if not out.prepared:await out.prepare(request)
                    await out.write(('event: '+item['type']+'\ndata: '+raw+'\n\n').encode())
            finally:
                if account:account(cfg['model'],usage)
            return out
        except asyncio.CancelledError:raise
        except Exception as exc:
            errors.append(str(exc) if type(exc)==ValueError else 'Codex 模型连接中断')
            return web.Response(status=400,text='Model relay stopped')
    app=web.Application(client_max_size=LIMIT)
    app.router.add_post('/responses',relay)
    runner=web.AppRunner(app,access_log=None,shutdown_timeout=2)
    await runner.setup()
    link=path.with_name('model.sock')
    try:
        if link.is_socket():link.unlink()
        await web.UnixSite(runner,str(link)).start()
        link.chmod(0o666)  # Restricted to the two service users by the private bridge directory.
        yield errors
    finally:
        await runner.cleanup()
        if link.is_socket():link.unlink()


async def rpc(ws,seq,method,params):
    await ws.send_json(dict(id=seq,method=method,params=params))
    while True:
        msg=await ws.receive_json(timeout=40)
        if msg.get('id')==seq and 'method' not in msg:
            if 'error' in msg:raise ValueError('Codex 接口未完成 '+method+'，请核实运行版本或会话。')
            return msg['result']


async def run_native(ws,task,cfg,tools,progress,image,more,errors):
    hello=await ws.receive_json(timeout=15)
    cwd=hello['cwd']
    await rpc(ws,1,'initialize',dict(clientInfo=dict(name='mydesk',version='4.4.0'),
                                    capabilities=dict(experimentalApi=True)))
    await ws.send_json(dict(method='initialized'))
    defs=catalog(tools)
    persistent=bool(task.get('workspace'))
    ctx=tools.turn.get('context',{})
    fingerprint=hashlib.sha256(encode(defs).encode()).hexdigest()
    prior=ctx.get('codex_thread') if persistent and ctx.get('codex_catalog')==fingerprint else None
    settings=dict(model=cfg['model'],modelProvider='mydesk',approvalPolicy='never',cwd=cwd,
                  developerInstructions=task['system'])
    thread=None
    if prior:
        try:
            thread=await rpc(ws,2,'thread/resume',dict(settings,threadId=prior,excludeTurns=True))
        except ValueError:
            tools.trace.append('原线程无法恢复，沿用对话历史')
    if thread is None:
        thread=await rpc(ws,3,'thread/start',dict(settings,ephemeral=not persistent,dynamicTools=defs))
    tid=thread['thread']['id']
    if persistent:
        ctx.update(codex_thread=tid,codex_catalog=fingerprint)
    content=[dict(type='text',text=task['prompt'])]
    if persistent and ctx.get('execution_receipt'):
        content.append(dict(type='text',text='MyDesk 服务端最终回执（覆盖之前的等待状态，仅作为事实）：'+encode(ctx['execution_receipt'])))
    if image:content.append(dict(type='image',url='data:'+image['mime']+';base64,'+image['data']))
    policy=dict(type='externalSandbox',networkAccess='restricted') if persistent else dict(type='readOnly')
    effort={'minimal':'low','max':'xhigh','none':'low'}.get(cfg.get('effort'),cfg.get('effort') or 'medium')
    turn=await rpc(ws,4,'turn/start',dict(threadId=tid,input=content,effort=effort,sandboxPolicy=policy))
    turn_id=turn['turn']['id']
    done=False
    final=''
    stream={}
    journey=progress if isinstance(progress,PublicTimeline) else None
    finished=set()
    operations={'commandExecution':'运行工作区命令','fileChange':'更新工作区文件',
                'webSearch':'查询公开资料','mcpToolCall':'调用外部工具'}
    seen=set()
    seq=10
    try:
        while True:
            try:msg=await ws.receive_json(timeout=1)
            except asyncio.TimeoutError:
                if errors:raise ValueError(errors[0])
                if more and (extra:=more()):
                    seq+=1
                    await ws.send_json(dict(id=seq,method='turn/steer',params=dict(threadId=tid,
                        expectedTurnId=turn_id,input=[dict(type='text',text=extra)])))
                continue
            method=msg.get('method','')
            info=msg.get('params',{})
            if 'id' in msg and method:
                if (method!='item/tool/call' or info.get('threadId')!=tid or info.get('turnId')!=turn_id
                        or not info.get('tool','').startswith('desk_') or info.get('callId') in seen):
                    await ws.send_json(dict(id=msg['id'],error=dict(code=-32601,message='Not authorized')))
                    continue
                seen.add(info['callId'])
                if len(seen)>128:raise ValueError('本轮工具调用已达上限')
                name=info['tool'][5:]
                action_id=('desk',info['callId'])
                if journey:journey.start(action_id,tools.label(name))
                else:progress(tools.label(name),'')
                try:
                    data=await tools.invoke(name,info['arguments'])
                    ok=True
                except ValueError as exc:
                    data=str(exc)[:200]
                    ok=False
                if journey:
                    accepted=ok and not (isinstance(data,dict) and (data.get('ok') is False or data.get('error')))
                    journey.end(action_id,accepted)
                if info.get('supportedResultFormat')=='structuredContent':
                    out=dict(success=True,structuredContent=data) if ok else dict(success=False,errorMessage=data)
                else:
                    out=dict(success=ok,contentItems=[dict(type='inputText',text=encode(data))])
                await ws.send_json(dict(id=msg['id'],result=out))
                continue
            if 'error' in msg and 'id' in msg:raise ValueError('补充指令未能送达，请复核本轮结果')
            if info.get('threadId')!=tid or info.get('turnId',turn_id)!=turn_id:continue
            if method=='item/agentMessage/delta':
                key=info.get('itemId')
                if key in finished:continue
                stream[key]=(stream.get(key,'')+info.get('delta',''))[:18000]
                if journey:journey.message(key,stream[key])
                else:progress('Codex 正在回复',stream[key])
            elif method=='item/started' and journey:
                item=info.get('item',{})
                if item.get('type') in operations and item.get('id'):
                    journey.start(('native',item['id']),operations[item['type']])
            elif method=='item/completed':
                item=info['item']
                kind=item.get('type')
                key=item.get('id')
                if key and key in finished:continue
                if key:finished.add(key)
                if kind in operations and journey:
                    token=('native',key)
                    if token not in journey.pending:journey.start(token,operations[kind])
                    good=item.get('status') not in ('failed','declined','cancelled','canceled','aborted') and item.get('exitCode') in (None,0) and not item.get('error')
                    journey.end(token,good)
                if kind=='agentMessage':
                    body=(item.get('text') or stream.get(key,'')).strip()[:18000]
                    commentary=item.get('phase')=='commentary'
                    if journey:
                        journey.message(key,body,completed=True,commentary=commentary)
                    if not commentary:final=body
                elif kind=='commandExecution':
                    tools.trace.append('Codex · 工作区命令 · 退出码 '+str(item.get('exitCode','未知')))
                elif kind=='fileChange':
                    tools.trace.append('Codex · 工作区文件 · '+str(item.get('status','')))
            elif method=='turn/completed' and info['turn']['id']==turn_id:
                done=True
                if errors:raise ValueError(errors[0])
                # A normal empty assistant message is still an error. Only a successful
                # server-side check is allowed to finish without a visible final answer.
                verified=isinstance(getattr(tools,'silent_check',None),dict)
                if info['turn']['status']!='completed' or (not final.strip() and not verified):
                    raise ValueError('Codex 未返回完整答复，请查看执行记录')
                return final
    finally:
        if not done:
            with suppress(Exception):
                await ws.send_json(dict(id=seq+1,method='turn/interrupt',params=dict(threadId=tid,turnId=turn_id)))


async def run_harness(path,task,config,provider,tools,meter,progress,router=None,image=None,more=None):
    if provider not in ORIGINS or config['base_url'].rstrip('/')!=ORIGINS[provider]:
        raise ValueError('模型服务地址与服务商不匹配')
    if provider=='deepseek':
        return await chat_tools(task,config,tools,meter,progress,router,more)
    key=task.get('workspace','ephemeral')
    if not re.fullmatch('ephemeral|[a-f0-9]{32}',key):raise ValueError('工作区编号无效')
    try:
        async with responses(path,config,meter,progress,router) as errors:
            async with aiohttp.ClientSession(connector=aiohttp.UnixConnector(path=str(path))) as s:
                async with s.ws_connect('http://localhost/session/'+key,max_msg_size=LIMIT) as ws:
                    return await run_native(ws,task,config,tools,progress,image,more,errors)
    except (OSError,aiohttp.ClientError,TypeError,TimeoutError) as exc:
        raise ValueError('Codex 会话连接中断，请查看执行记录') from exc


async def chat_tools(task,cfg,tools,meter,progress,router,more):
    """Optional DeepSeek model via Chat Completions; no second agent runtime."""
    messages=[dict(role='system',content=task['system']),dict(role='user',content=task['prompt'])]
    for _ in range(64):
        if more and (extra:=more()):messages.append(dict(role='user',content=extra))
        specs=[dict(type='function',function=dict(name=s['name'],description=s['description'],
                parameters=s['inputSchema'])) for s in tools.schemas if s['name'] in tools.visible()]
        body=dict(model=cfg['model'],messages=messages,stream=True,tools=specs,stream_options={'include_usage':True},
                  thinking={'type':'disabled'})
        if cfg.get('effort') in ('high','max'):body.update(thinking={'type':'enabled'},reasoning_effort=cfg['effort'])
        usage=None
        text=reason=''
        calls={}
        meter()
        try:
            async for raw,delta in stream_model(cfg,'deepseek',body,router):
                item=json.loads(raw)
                usage=item.get('usage') or usage
                if not item.get('choices'):continue
                fragment=item['choices'][0].get('delta',{})
                reason+=fragment.get('reasoning_content') or ''
                text+=delta
                if delta:progress('正在回复',text[:18000])
                for c in fragment.get('tool_calls',[]):
                    call=calls.setdefault(c['index'],dict(id='',type='function',function=dict(name='',arguments='')))
                    if c.get('id'):call['id']=c['id']
                    for k in ('name','arguments'):call['function'][k]+=c.get('function',{}).get(k) or ''
        finally:
            if METER.get():METER.get()(cfg['model'],usage)
        if not calls:
            if not text.strip():raise ValueError('模型未返回答复')
            return text[:18000]
        reply=dict(role='assistant',content=text,tool_calls=list(calls.values()))
        if reason:reply['reasoning_content']=reason
        messages.append(reply)
        for call in calls.values():
            f=call['function']
            timeline=progress if isinstance(progress,PublicTimeline) else None
            if timeline:timeline.start(call['id'],tools.label(f['name']))
            else:progress(tools.label(f['name']),'')
            try:result=await tools.invoke(f['name'],json.loads(f['arguments']))
            except ValueError as exc:
                result=str(exc)[:200]
                if timeline:timeline.end(call['id'],False)
            else:
                if timeline:timeline.end(call['id'],not (isinstance(result,dict) and (result.get('ok') is False or result.get('error'))))
            messages.append(dict(role='tool',tool_call_id=call['id'],content=encode(result)))
    raise ValueError('本阶段模型调用已达上限')
