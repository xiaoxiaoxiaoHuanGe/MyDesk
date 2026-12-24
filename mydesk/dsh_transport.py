"""One pinned engine per task. The offline SDK never receives a provider key."""
import asyncio
import json
from contextlib import suppress
import aiohttp
from .billing import METER

from .assistant_api import PublicResolver

ORIGINS={'openai':'https://api.openai.com/v1','deepseek':'https://api.deepseek.com'}
LIMIT=8*1024*1024


NATIVE={'bash','read','write','edit','apply_patch','glob','grep','todo_write','job_kill','job_list','job_output','read_image'}

class NativeCalls:
    """Bind an SDK approval to the provider's exact streamed call, once."""
    def __init__(self):
        self.parts={}

    def record(self,item):
        if item.get('type')=='response.output_item.done':
            x=item.get('item',{})
            if x.get('type')=='function_call':self.parts[x.get('call_id')]=[x.get('call_id'),x.get('name'),x.get('arguments')]
        for choice in item.get('choices') or []:
            for x in (choice.get('delta') or {}).get('tool_calls') or []:
                f=x.get('function') or {}
                p=self.parts.setdefault(x.get('index',0),['','',''])
                p[0]+=x.get('id') or ''
                p[1]+=f.get('name') or ''
                p[2]+=f.get('arguments') or ''

    def take(self,cid,name):
        if not cid or name not in NATIVE:return
        hits=[k for k,v in self.parts.items() if v[:2]==[cid,name]]
        if len(hits)!=1:return
        raw=self.parts.pop(hits[0])[2]
        if not isinstance(raw,str) or len(raw)>2800:return
        try:a=json.loads(raw)
        except ValueError:return
        if isinstance(a,dict):return a


def request_body(cfg,provider,data,image,enable_native=False):
    def permit(n):return n.startswith('mcp__mydesk__') or (enable_native and n in NATIVE)
    if provider not in ORIGINS or cfg['base_url'].rstrip('/')!=ORIGINS[provider]:
        raise ValueError('当前模型服务地址与所选服务商不一致，未发送请求')
    native=provider=='openai' and 'input' in data
    messages=[dict(x) for x in data['input' if native else 'messages']]
    if image:
        if provider!='openai':raise ValueError('图片输入请手动选择 OpenAI')
        target=next(m for m in messages if m['role']=='user')
        link='data:'+image['mime']+';base64,'+image['data']
        text=target['content']
        target['content']=([dict(type='input_text' if native else 'text',text=text)] if isinstance(text,str) else list(text))+[
            dict(type='input_image',image_url=link) if native else dict(type='image_url',image_url={'url':link})]
    if native:
        allowed=[dict(t,strict=False) for t in data.get('tools',[]) if t.get('type')=='function'
                 and permit(t.get('name',''))]
        out=dict(model=cfg['model'],input=messages,stream=True,store=False,max_output_tokens=8192,
                 include=['reasoning.encrypted_content'])
        if allowed:out['tools']=allowed
        if cfg.get('effort'):out['reasoning']={'effort':cfg['effort']}
        return out
    tools=[item for item in data.get('tools',[]) if item.get('type')=='function' and
           permit(item.get('function',{}).get('name',''))]
    body=dict(model=cfg['model'],messages=messages,stream=True)
    if tools:body['tools']=tools
    if provider=='openai':
        body.update(store=False,max_completion_tokens=8192)
    else:
        body.update(max_tokens=8192,thinking={'type':'disabled'},stream_options={'include_usage':True})
        if cfg.get('effort') in ('high','max'):
            body.update(thinking={'type':'enabled'},reasoning_effort=cfg['effort'])
    return body


def text_delta(item):
    if item.get('type')=='response.output_text.delta':return item.get('delta') or ''
    choices=item.get('choices') or []
    if not choices:return ''
    text=choices[0].get('delta',{}).get('content')
    return text if isinstance(text,str) else ''


async def stream_model(cfg,provider,body,router):
    proxy=router.select(cfg) if router else cfg.get('proxy')
    timeout=aiohttp.ClientTimeout(total=150,connect=12,sock_read=80)
    connector=aiohttp.TCPConnector(resolver=PublicResolver())
    try:
        async with aiohttp.ClientSession(connector=connector,timeout=timeout,
                                         cookie_jar=aiohttp.DummyCookieJar(),read_bufsize=262144) as session:
            headers={'Authorization':'Bearer '+cfg['api_key']}
            suffix='/responses' if 'input' in body else '/chat/completions'
            async with session.post(ORIGINS[provider]+suffix,headers=headers,json=body,
                                   proxy=proxy or None,allow_redirects=False) as r:
                if r.status!=200:
                    if r.status in (401,403):raise ValueError('所选模型拒绝访问，请检查密钥和模型权限。')
                    if r.status==429:raise ValueError('所选模型额度不足或请求过于频繁。')
                    raise ValueError(f'所选模型返回 HTTP {r.status}，请检查模型设置。')
                total=0
                async for line in r.content:
                    total+=len(line)
                    if total>LIMIT:raise ValueError('模型输出过长')
                    if not line.startswith(b'data:'):continue
                    raw=line[5:].strip()
                    if raw==b'[DONE]':return
                    if cfg['api_key'].encode() in raw:raise ValueError('响应含敏感信息，已拦截')
                    item=json.loads(raw)
                    if item.get('error') or item.get('type') in ('response.failed','response.incomplete','error'):
                        raise ValueError('模型未完整回复，请检查所选服务或缩短任务。')
                    yield raw.decode(),text_delta(item)
                    if item.get('type')=='response.completed':return
                raise ValueError('模型连接意外结束，未重复执行')
    except (aiohttp.ClientError,TimeoutError,OSError):
        raise ValueError('所选模型连接失败，请检查线路。未切换模型。') from None


async def run_harness(path,task,config,provider,tools,meter,progress,router=None,image=None,more=None):
    """Relay bounded JSON messages from a single-use Unix connection."""
    try:
        reader,writer=await asyncio.open_unix_connection(str(path),limit=LIMIT)
    except OSError:
        raise ValueError('DSH 运行服务暂不可用，请稍后重试') from None

    async def send(data):
        payload=json.dumps(data,ensure_ascii=False,allow_nan=False).encode()
        if len(payload)>LIMIT:raise ValueError('任务数据过大')
        writer.write(payload+b'\n')
        await writer.drain()

    try:
        await send(dict(task,model=config['model'],tools=tools.schemas,native=provider=='openai'))
        native=getattr(tools,'native_approval',None)
        issued=NativeCalls()
        count=0
        calls=0
        last=''
        while True:
            line=await asyncio.wait_for(reader.readline(),timeout=175)
            if not line:raise ValueError('DSH 任务连接中断，已停止本轮')
            msg=json.loads(line)
            if msg['kind']=='model':
                count+=1
                if count>64:raise ValueError('本阶段已达到 64 次模型调用上限，工作区文件仍保留。')
                issued=NativeCalls()
                body=request_body(config,provider,msg['body'],image,bool(native))
                if 'tools' in body and hasattr(tools,'model_tools'):
                    body['tools']=tools.model_tools(body['tools'])
                if task.get("system"):
                    # Full SDK owns its base prompt. Keep MyDesk business instructions at system priority.
                    field='input' if 'input' in body else 'messages'
                    body[field].insert(0,dict(role='system',content=task['system']))
                if more:
                    extra=more()
                    if extra:body['input' if 'input' in body else 'messages'].append(dict(role='user',content='补充要求：'+extra))
                meter()
                last=''
                progress('正在分析' if count==1 else '正在汇总',last)
                usage=None
                try:
                    async for raw,text in stream_model(config,provider,body,router):
                        item=json.loads(raw)
                        if native:issued.record(item)
                        usage=(item.get('response') or {}).get('usage') or item.get('usage') or usage
                        await send({'chunk':raw})
                        if text:
                            last=(last+text)[:18000]
                            progress('正在回复',last)
                finally:
                    if METER.get():METER.get()(config['model'],usage)
                await send({'done':True})
                for _,name,_ in issued.parts.values():
                    if name in NATIVE:
                        progress('调用 DSH · '+name,'')
                        tools.trace.append('DSH 请求 · '+name)
            elif msg['kind']=='approval':
                name=msg.get('tool','')
                args=issued.take(msg.get('call'),name)
                approved=bool(native and args and await native(name,args))
                await send(dict(approved=approved))
                if native:tools.trace.append(('单次批准 · ' if approved else '未批准 · ')+name)
            elif msg['kind']=='tool':
                calls+=1
                if calls>128:raise ValueError('本阶段工具调用次数已达上限')
                name=msg['name']
                progress(tools.label(name),'')
                try:
                    payload=await tools.invoke(name,msg['args'])
                except ValueError as error:
                    await send({'result':str(error)[:180],'error':True})
                else:
                    await send({'result':payload})
                    if name=='host_script' and (getattr(tools,'maintenance',None) or {}).get('action')=='host_script':
                        return '生产脚本待审核'
            elif msg['kind']=='end':
                if count==0 or not msg['reply']:raise ValueError('未收到完整的回答')
                return msg['reply'][:18000]
            else:
                raise ValueError('DSH 未完成本次推理，请稍后重试')
    except (ConnectionError,OSError,asyncio.TimeoutError):
        raise ValueError('DSH 运行超时或中断，请查看执行记录') from None
    finally:
        writer.close()
        with suppress(ConnectionError,OSError):await writer.wait_closed()
