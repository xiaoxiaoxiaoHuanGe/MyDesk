"""Resolve a user's request against active incidents, never model-provided commands."""
import asyncio
import re
from uuid import uuid4
from . import operations
from .steward import NAMES
from .assistant import _reply

LA='service.la.kdump.service'
NEG=r'不要|别|不用|不需要|不必|先不|暂不|不能|怎么|如何|能否|是否|可以吗|[?？]|如果|假如|只查|只看|只读|取消|邮件|日志里|附件|通知里|https?://|为什么|不允许|保留转储|不处理|不修|只分析|先分析|不改|仅查询|不执行|不动|不操作'
ACTION=r'修复|解决|恢复|排除|处理一下|帮我处理|请处理|搞定|修好|修一下|一并处理|都处理|去处理'
SUBJECT=r'服务器|主机|告警|故障|工作台|需要处理|异常|\.service|kdump|motd-news'

def requested(q):
    return bool(not re.search(NEG+'|域名|部署|证书|提醒|步数|签到|磁盘|网络|网站|解析|DNS|GitHub',q,re.I)
                and re.search(ACTION,q) and re.search(SUBJECT,q,re.I))

def active(w,q):
    hosts=set()
    if '北京' in q:hosts.add('beijing')
    if re.search('洛杉矶|美国',q):hosts.add('la')
    units={x.lower() for x in re.findall(r'[a-zA-Z0-9_.@-]+\.service',q,re.I)}
    for n in ('kdump','motd-news'):
        if n in q.lower():units.add(n+'.service')
    out=[]
    for row in w.db.execute("SELECT * FROM events WHERE active=1 AND subject LIKE 'service.%' ORDER BY subject"):
        key=row['subject']
        _,host,name=key.split('.',2)
        if host not in NAMES or hosts and host not in hosts or units and name.lower() not in units:continue
        out.append((key,row['id'],host,name))
    named=[i for i in out if i[3].lower() in q.lower()]
    return named or out

async def inspect(w,item):
    key,ident,host,name=item
    from .service_expectations import stored
    if stored(w).get(key,{}).get('expected')=='stopped':
        return '该服务应保持停止。意外启动仅告警，不建议重启。',None
    t,s=w.latest(host)
    stale=not t or w.now()-t>=210
    if host=='beijing':
        try:
            info=await operations.rpc(dict(op='diagnose',request_id=uuid4().hex,target=name),16)
            return info['summary'],dict(action='repair',target=name) if info.get('repair') else None
        except ValueError as exc:return str(exc),None
    if stale:return '节点数据过期，等待重新上报。',None
    if key==LA:
        d=s.get('kdump',{})
        if not d:return '节点尚未上报 Kdump 诊断数据。',None
        msg=f"状态 {d.get('state')}，启动 {d.get('enabled')}，退出码 {d.get('exit')}，预留 {d.get('reserved')} 字节，内存 {d.get('memory')} KiB。"
        if (d.get('state')=='failed' and d.get('auto') is True and d.get('enabled')=='enabled'
            and d.get('exit')==1 and d.get('reserved')==0 and 0<d.get('memory',0)<1200000):
            return msg+'自动预留为零，可审批停用，保留转储需另行安排维护。',dict(action='la_kdump',snapshot=d)
        return msg,None
    row=next((v for v in s.get('services',[]) if v.get('name')==name),{})
    return '节点状态 '+str(row.get('state','未知'))+'。未授权远程操作该单元。',None

async def diagnostics(w,q):
    out=[]
    for item in active(w,q)[:6]:
        summary,params=await inspect(w,item)
        out.append(dict(host=NAMES[item[2]],service=item[3],diagnosis=summary,can_propose=bool(params)))
    return out

async def handle(engine,job,q,ids=None):
    w=engine.watch
    items=active(w,q)
    if ids is not None:
        items=[i for i in items if i[1] in ids]
        if not items:return _reply('诊断后告警已变化，未执行。')
    if not items:return None
    if len(items)>6:return _reply('当前有多项服务告警，请按主机或单元名称指定处理范围。')
    if re.search('保留|启用|开启|重启|恢复转储',q) and any(x[0]==LA for x in items):
        return _reply('保留 Kdump 需要先核对可预留内存并单独安排维护窗口。本轮未停用转储或重启主机。')
    lines=[]
    trace=[]
    changed=False
    for i,item in enumerate(items):
        key,ident,host,name=item
        title=NAMES[host]+' · '+name
        job.update('检查 '+title,'\n'.join(lines))
        summary,params=await inspect(w,item)
        trace.append(title+' · '+summary)
        job.data['trace']=trace.copy()
        cur=w.current(key)
        if not cur or cur['id']!=ident:
            lines.append(title+' · 告警已变化，未操作。')
            continue
        if not params:
            lines.append(title+' · '+summary+' 未执行修改。')
            continue
        if job.data.get('amendments'):
            lines.append('收到新要求，停止后续操作。')
            break
        job.signal=asyncio.Event()
        job.answer=None
        job.proof=''
        job.data.pop('approval_id',None)
        result=await operations.perform(engine,job,dict(params,slot=i),incident=item,
            prefix=('\n'.join(lines)+'\n' if lines else '')+f'第 {i+1}/{len(items)} 项，仅确认以下操作\n')
        job.in_effect=False
        job.data.update(state='running')
        job.data.pop('approval_id',None)
        lines.append(title+' · '+result['reply'])
        changed|=result['changed']
        job.data['changed']=changed
        if result['changed'] and host=='beijing':
            cur=w.current(key)
            if cur and cur['id']==ident:
                w.put('counter:'+key,[w.now(),0])
                w.resolve(key,result['reply'])
        if '过期' in result['reply'] or w.cfg['paused']:break
    return _reply('\n\n'.join(lines),changed=changed,engine='DSH',trace=trace,evidence='\n'.join(trace))

async def remote_unit(w,name):
    at,sample=w.latest('la')
    boot=sample.get('kdump',{}).get('boot') if sample else None
    if not boot or w.now()-at>210:raise ValueError('洛杉矶节点离线或缺少本次开机标识。')
    if (w.get('la_ticket') or {}).get('until',0)>w.now():raise ValueError('已有洛杉矶操作正在等待回执。')
    ticket=await operations.rpc(dict(op='la_inspect',request_id=uuid4().hex,target=name,boot=boot),10)
    if (w.get('la_ticket') or {}).get('until',0)>w.now():raise ValueError('已有洛杉矶请求。')
    w.put('la_ticket',ticket)
    try:
        while w.now()<ticket['until']:
            result=w.get('la_result') or {}
            if result.get('id')==ticket['id']:
                if not result.get('ok'):raise ValueError('洛杉矶未查到该单元或状态已变化。')
                return result['detail'],boot
            await asyncio.sleep(1)
        raise ValueError('洛杉矶实时查询超时，请稍后重新查验。')
    finally:
        if (w.get('la_ticket') or {}).get('id')==ticket['id']:w.put('la_ticket',None)

def heartbeat(w,data,response):
    ticket=w.get('la_ticket')
    if not ticket:return
    if ticket['until']<=w.now():
        w.put('la_ticket',None)
        return
    r=data.get('kdump_receipt') or {}
    d=data.get('kdump') or {}
    if ticket.get('op') in ('inspect','restart'):
        if d.get('boot')!=ticket['boot']:return
        if r.get('id')==ticket['id']:
            ok=r.get('ok') is True
            if ticket['op']=='restart':
                ok=ok and any(row.get('name')==ticket['unit'] and row.get('state')=='active' for row in data.get('services',[]))
            w.put('la_result',dict(id=ticket['id'],ok=ok,detail=r.get('detail',{})))
            w.put('la_ticket',None)
        elif ticket['op']=='inspect' or (not w.cfg['paused'] and not (w.path/'PAUSE').exists() and w.get('mode')!='observe'):
            response['repair_ticket']=ticket
        return
    if r.get('id')==ticket['id']:
        ok=r.get('ok') is True and d.get('state')=='inactive' and d.get('enabled')=='disabled' and d.get('boot')==ticket.get('boot')
        if ok:
            w.put('counter:'+LA,[w.now(),0])
            w.resolve(LA,'已按批准停用 Kdump，节点复核为 inactive / disabled，崩溃转储不可用。')
        w.put('la_result',dict(id=ticket['id'],ok=ok))
        w.put('la_ticket',None)
    elif not w.cfg['paused'] and not (w.path/'PAUSE').exists() and w.current(LA):
        response['repair_ticket']=ticket

async def dispatch(w,job,ticket):
    w.put('la_ticket',ticket)
    job.update('等待洛杉矶回执和节点复查','仅派发本次获批操作，正在等待节点核验。')
    while w.now()<ticket['until']:
        result=w.get('la_result') or {}
        if result.get('id')==ticket['id']:
            if ticket.get('op')=='restart':
                return dict(ok=result['ok'],message='洛杉矶 · '+ticket['unit']+(' 已重启，服务和节点均复核为 active。' if result['ok'] else ' 未验证恢复，可能状态已变化或重启失败，未重复执行。'))
            if result['ok']:return dict(ok=True,message='已按批准停用 Kdump，节点复核 inactive / disabled，未重启主机。崩溃转储不可用。')
            break
        await asyncio.sleep(2)
    return dict(ok=False,message='节点未确认成功，请重新检查状态。告警保留，未自动重试。')
