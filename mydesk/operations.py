"""Host operations bridge. Writing to a host requires a direct, approved user request."""
import asyncio
from contextlib import nullcontext
import json
from pathlib import Path
import re
from uuid import uuid4

SOCKET=Path('/operations/control.sock')
BLOCK=re.compile(r'不要|不用|不需要|是否|能否|可否|想问|可以吗|别|暂不|不能|如果|假如|怎么|如何|撤销|取消|邮件|笔记|通知里|日志里|[?？]|吗[。！]?$|洛杉矶|美国')
URL=re.compile(r'https://github\.com/[a-zA-Z0-9][a-zA-Z0-9-]*/[a-zA-Z0-9_][a-zA-Z0-9._-]*/?(?![a-zA-Z0-9._/?#-])')
VERBS={'重启':'restart','重新启动':'restart','停止':'stop','启动':'start','修复':'repair','恢复':'repair','排障并修复':'repair'}

def intent(text):
    if BLOCK.search(text):return None
    urls=URL.findall(text)
    if urls:
        if len(urls)!=1:return None
        remainder=URL.sub(' ',text)
        if not re.search('部署|上线|更新|回滚|回退|安装',remainder):return None
        domain=re.search(r'(?i)(?:https?://)?([a-z0-9][a-z0-9-]*\.[a-z0-9.-]+\.[a-z]{2,})',remainder)
        port=re.search(r'(?:内部端口|容器端口|监听端口|端口)\s*[:：为]?\s*(\d{1,5})',remainder)
        return dict(url=urls[0],action='rollback' if re.search('回滚|回退',remainder) else 'deploy',
                    auto_domain=not domain and not re.search('只在本机|仅本机|只部署到本机|不绑定|不解析|不公开|仅内网|不需要域名',remainder),
                    domain=domain[1].lower() if domain else '',port=int(port[1]) if port else 0)
    match=re.fullmatch(r'(?:麻烦|请|现在|给我|帮我|直接|请你|把|在|北京服务器上|北京服务器|，|\s)*'
                       r'(重启|重新启动|停止|启动|修复|恢复|排障并修复)(?:一下|北京(?:服务器)?|上|的|容器|服务|Docker|docker|应用|项目|\s)*'
                       r'([a-zA-Z0-9][a-zA-Z0-9._-]{0,78})(?:这个|的|容器|服务|项目|应用|吧|。|！|\s)*',text.strip())
    if match:return dict(action=VERBS[match[1]],target=match[2])

async def rpc(fields,timeout):
    try:
        async with asyncio.timeout(timeout):
            reader,writer=await asyncio.open_unix_connection(str(SOCKET),limit=8*1024*1024)
            try:
                writer.write(json.dumps(fields).encode()+b'\n')
                await writer.drain()
                out=json.loads(await reader.readline())
                if 'error' in out:raise ValueError(out['error'])
                return out
            finally:writer.close()
    except (TimeoutError,OSError,json.JSONDecodeError):
        raise ValueError('运维连接中断，请先核对目标现状，未重复发送。') from None

async def dns_notice_states(targets):
    if not targets:return {}
    try:
        result=await rpc(dict(op='dns_read',request_id=uuid4().hex,query=dict(what='notice_states',targets=targets)),15)
    except (OSError,ValueError,TypeError):
        return {}
    return result if isinstance(result,dict) else {}

async def perform(engine,job,params,*,incident=None,prefix=''):
    from .assistant import _reply
    d=job.data
    rid=d['request_id']
    if engine.watch.get('mode','managed')=='observe':return _reply('观察模式只做诊断，未执行变更。')
    if engine.watch.cfg['paused'] or (engine.watch.path/'PAUSE').exists():
        return _reply('运维操作已暂停，请先在管理页恢复。')
    job.in_effect=False
    dns=params.get('action')=='dns'
    live=params.get('action')=='live_change'
    patch=live or params.get('action')=='patch'
    job.update('正在核实解析记录' if dns else '正在核对仓库和部署条件' if 'url' in params else '正在检查目标服务','')
    try:proposal=await rpc(dict(params,op='prepare',request_id=rid),110)
    except ValueError as e:return _reply(str(e))
    aid=proposal['approval_id']
    desc=prefix+proposal['description']
    if live:desc=desc.split('\n---\n',1)[0].replace('请核对备份与脚本。','')
    if incident and d.get('amendments'):return _reply('收到新要求，未执行。')
    script=params.get('action')=='host_script'
    d.update(progress='生产脚本审批' if script else '等待确认',state='approval',approval_id=aid,
             reply=desc if script else desc+('\n重要操作，需再次确认。' if proposal.get('sensitive') else ''))
    engine.persist(job)
    try:await asyncio.wait_for(job.signal.wait(),900)
    except TimeoutError:return _reply('审批已过期，未执行。')
    if not job.answer:return _reply('已拒绝，未执行服务器操作。')
    if not getattr(job,'proof','') or engine.watch.get('mode','managed')=='observe' or engine.watch.cfg['paused'] or (engine.watch.path/'PAUSE').exists():
        return _reply('权限已变化或缺少本人授权，未执行。')
    job.in_effect=True
    job.update('执行并核验中',desc)
    watch=engine.watch
    subject='ops:'+aid
    title='洛杉矶服务器 · 运维' if params.get('action') in ('la_kdump','la_unit') else '北京服务器 · 运维'
    if incident:
        cur=watch.current(incident[0])
        if not cur or cur['id']!=incident[1]:return _reply('告警已变化，原审批失效。')
    preview=desc
    if script:desc='生产脚本 · '+params['goal']+' · '+aid[:8]
    if live:desc='已申请 '+params['kind']+' · '+params['target']
    watch.event(subject,title,desc,'执行中',active=True)
    try:
        result=await rpc(dict(op='commit',request_id=rid,approval_id=aid,proof=job.proof,slot=params.get('slot')),650)
        if result.get('ticket'):
            from .repairs import dispatch
            result=await dispatch(watch,job,result['ticket'])
        if result.get('approval_id'):
            aid=result['approval_id']
            job.in_effect=False
            job.signal=asyncio.Event()
            job.proof=''
            job.answer=None
            d.update(progress='重要操作二次确认',state='approval',approval_id=aid,
                     reply=('二次确认 · 请逐项核对生产操作和影响。\n' if live else '二次确认 · 修改生产应用代码并替换容器。\n' if patch else '二次确认 · 本次操作可能影响网站、邮件或域名委派。\n')+preview)
            engine.persist(job)
            try:await asyncio.wait_for(job.signal.wait(),900)
            except TimeoutError:job.answer=False
            except asyncio.CancelledError:
                watch.event(subject,title if patch else 'DNSPod',desc,'未执行')
                raise
            if not job.answer or not job.proof or watch.get('mode','managed')=='observe' or watch.cfg['paused'] or (watch.path/'PAUSE').exists():
                watch.event(subject,title if patch else 'DNSPod',desc,'未执行')
                return _reply('未完成二次确认，项目未修改。' if patch else '未完成二次确认，解析未修改。')
            job.in_effect=True
            job.update('正在执行并复核生产操作' if live else '正在构建、切换和验证' if patch else '正在写入并验证 DNS',desc)
            result=await rpc(dict(op='commit',request_id=rid,approval_id=aid,proof=job.proof,slot=params.get('slot')),650)
    except ValueError as e:
        result={'message':str(e),'ok':False}
    if script:
        status='命令退出正常，待业务复核' if result['ok'] else '需核实'
        watch.event(subject,title,desc,status)
        return _reply(result['message'],changed=result['ok'],evidence=desc,engine='MyAgent',executed=True)
    status='等待传播' if result.get('pending') else '已验证' if result['ok'] else '需核实'
    receipt=result.get('dns') if dns and result['ok'] else None
    supersedes=receipt and receipt['confirmed']
    with watch.db if supersedes else nullcontext():
        if supersedes:
            # The DNSPod readback confirms replacement even if recursive caches still lag.
            watch.db.execute('BEGIN')
            watch.db.execute("""UPDATE events SET notify=0
                WHERE subject LIKE 'ops:%' AND notify=1 AND status='等待传播'
                AND json_extract(action,'$.dns.zone')=? AND json_extract(action,'$.dns.id')=?""",
                (receipt['zone'],receipt['id']))
        watch.event(subject,title,desc+'\n'+result['message'],status,notify=True,
                    action={'dns':dict(receipt,op=params['change']['action'])} if receipt else None)
    return _reply(result['message'],changed=result['ok'],evidence=desc,engine='MyAgent')
