"""Offline-capable MyAgent scheduler and Android bridge (run as python -m mydesk.steward_server)."""
import asyncio
from contextlib import suppress
import hashlib
import json
import logging
import os
from pathlib import Path
import signal
from zoneinfo import ZoneInfo

from aiohttp import web
from .steward import Watch,stamp
from .steward_chat import Operator,summary
from .steward_link import RemoteDesk,Unavailable,socket_server
from .assistant_api import MODEL_METER,OPENAI_ROUTER
from .dsh_routes import Router
from .dsh_engine import Engine

class Service:
    def __init__(self,path,link,tokens,user,zone='Asia/Shanghai',bridge=None,routes=None):
        path.mkdir(mode=0o700,parents=True,exist_ok=True)
        self.path,self.link,self.user=path,link,user
        self.w=Watch(path,tokens,zone=zone)
        self.desk=RemoteDesk(link/'desk.sock',zone)
        self.assistant=Operator(self.desk,path,self.w)
        self.router=Router(routes,self.network_event) if routes else None
        if self.router:self.router.outage=bool(self.w.get('openai_outage',False))
        self.routing=None
        self.engine=Engine(self.assistant,user,bridge,self.router) if bridge else None
        self.task=None
        self.last=self.w.now()
        self.server=None

    def network_event(self,title,detail):
        self.w.put('openai_outage',self.router.outage)
        self.w.event('ai-egress',title,detail,'告警' if self.router.outage else '已切换',notify=True)

    async def request(self,data):
        op=data['op']
        if op=='health':
            if self.w.now()-self.last>150:raise Unavailable('调度延迟')
            if self.engine and not self.engine.online():raise Unavailable('Codex 运行服务离线')
            return {'ok':True}
        if op=='node':
            return self.w.report(data['token'],data['payload'])
        if op=='request' and data['user']==self.user:
            self.desk.github=bool(data.get('github'))
            zone=data.get('zone',self.desk.config['timezone'])
            self.w.zone=ZoneInfo(zone)
            self.desk.config['timezone']=zone
            route=OPENAI_ROUTER.set(self.router)
            meter=MODEL_METER.set(self.w.consume)
            from .billing import METER
            usage=METER.set((lambda m,u:self.engine.ledger.add('other',m,u)) if self.engine else None)
            try:
                action=data['action']
                if self.engine and action in ('engine','start','progress','amend','interrupt','decision','files'):
                    result=await self.engine.request(action,data['payload'])
                    if action=='engine':
                        result['runtime_engine']=result['engine']
                        # Android through 4.3.0 checks this legacy protocol marker before sending.
                        if data['payload'].get('runtime_protocol',1)==1:
                            result['engine']='DSH'
                    if action=='decision':
                        from .autopilot import flush
                        try:await asyncio.wait_for(flush(self.w,self.desk),3)
                        except Exception:logging.warning('Approval archive queued for retry')
                    return result
                if self.engine and action=='chat' and self.engine.selected()!='openai' and not data['payload'].get('confirm_id'):
                    raise ValueError('请升级 App 以使用手动选择的模型。未更换服务商。')
                return await self.assistant.request(self.user,action,data['payload'])
            finally:
                OPENAI_ROUTER.reset(route)
                MODEL_METER.reset(meter)
                METER.reset(usage)
        raise ValueError('未授权的助手请求')

    async def start(self,background=True,port=None):
        self.server=await socket_server(self.link/'agent.sock',self.request)
        if port:
            # Only host-local machine reports and a liveness boolean. No business API.
            async def receive(request):
                token=request.headers.get('Authorization','')
                if not token.startswith('Bearer '):raise web.HTTPForbidden()
                try:return web.json_response(self.w.report(token[7:],await request.json()))
                except (ValueError,TypeError,KeyError,AttributeError):raise web.HTTPForbidden()
            async def health(request):
                if self.w.now()-self.last>150:raise web.HTTPServiceUnavailable()
                if self.engine and not self.engine.online():raise web.HTTPServiceUnavailable()
                return web.json_response({'ok':True})
            local=web.Application(client_max_size=262144)
            local.router.add_get('/api/myagent/health',health)
            local.router.add_post('/api/myagent/node',receive)
            self.local=web.AppRunner(local,access_log=None)
            await self.local.setup()
            await web.TCPSite(self.local,'127.0.0.1',port).start()
        if background:
            self.task=asyncio.create_task(self.run())
            if self.router:self.routing=asyncio.create_task(self.router.run())

    async def close(self):
        if self.routing:
            self.routing.cancel()
            with suppress(asyncio.CancelledError):await self.routing
        if self.task:
            self.task.cancel()
            with suppress(asyncio.CancelledError):await self.task
        if self.server:await self.server.cleanup()
        if hasattr(self,'local'):await self.local.cleanup()
        if getattr(self,'discovery',None):
            self.discovery.cancel()
            with suppress(asyncio.CancelledError):await self.discovery
        if self.engine:await self.engine.close()
        self.w.db.close()

    async def run(self):
        while True:
            try:
                async with asyncio.timeout(95):await self.tick()
            except (Unavailable,TimeoutError):
                logging.warning('工作台同步暂不可用，巡检记录保留')
            except Exception as exc:
                logging.error('值守任务失败 %s',type(exc).__name__)
            await asyncio.sleep(25)

    async def tick(self):
        w=self.w
        w.maintenance()
        from .autopilot import flush,discover
        await flush(w,self.desk)
        if self.engine and self.server and (not getattr(self,'discovery',None) or self.discovery.done()):
            self.discovery=asyncio.create_task(discover(self.engine))
        self.last=w.now()
        now=w.local().strftime('%H:%M')
        if (self.path/'PAUSE').exists() and not w.cfg['paused']:
            w.manage(dict(op='settings',paused=True))
        if w.now()-w.get('last_tasks',0)>=60:
            tasks=await self.desk.call('tasks')
            if w.get('rules',{}) or any('workbuddy' in x['name'].lower().replace(' ','') for x in tasks):
                from .investigation import reconcile
                tasks=await reconcile(w,self.desk,tasks)
            dispatch=w.tasks(tasks)
            w.put('last_tasks',w.now())
            for task in dispatch:
                if w.cfg['paused'] or not w.get('allow:'+task['id']):continue
                try:
                    receipt=await self.desk.call('retry',id=task['id'],run_id=task['run_id'],attempt=task['attempt'])
                except ValueError:receipt={'status':'unknown','message':'派发结果待核实，未重复提交'}
                w.event('retry:'+task['id'],task['name']+' · 补执行',receipt['message'],
                        {'queued':'已派发','failed':'未执行'}.get(receipt['status'],'待核实'),notify=True)
        from .agent_four import tick as automate,permit
        if w.now()-w.get('automation_tick',0)>=30:
            w.put('automation_tick',w.now())
            try:await automate(w,self.desk)
            except Exception as exc:logging.warning('Automation tick %s',type(exc).__name__)
        if self.engine:self.engine.suggest()
        if (w.cfg['brief'] and not w.cfg['paused'] and now>=w.cfg['brief_time']
                and int(now[:2])*60+int(now[-2:])-int(w.cfg['brief_time'][:2])*60-int(w.cfg['brief_time'][-2:])<60
                and w.get('last_brief')!=w.day()):
            state=await self.desk.snapshot()
            if w.cfg['brief'] and not w.cfg['paused']:
                w.event('brief:'+w.day(),'每日简报 · '+w.day(),summary(w,state),'已生成',notify=True)
                w.put('last_brief',w.day())
        begin,end=w.cfg['quiet_start'],w.cfg['quiet_end']
        quiet=(begin<=now<end) if begin<=end else (now>=begin or now<end)
        queue=[]
        dns_targets={}
        for r in w.db.execute("SELECT * FROM events WHERE notify=1 ORDER BY t LIMIT 50"):
            if not permit(w,r['subject'],r['status'],r['approval']):
                w.db.execute('UPDATE events SET notify=0 WHERE id=?',(r['id'],))
                continue
            if quiet and not r['approval'] and not r['subject'].startswith(('offline:','brief:','decision:','automation:')):continue
            msgid=hashlib.sha256((r['id']+r['status']+str(r['t'])).encode()).hexdigest()
            queue.append(dict(id=msgid,title=r['title']+' · '+r['status'],detail=r['detail'],
                              event=r['id'],ts=r['t'],status=r['status']))
            if r['status']=='等待传播' and r['subject'].startswith('ops:'):
                receipt=json.loads(r['action']).get('dns',{})
                if receipt.get('op') in ('create','modify'):
                    dns_targets[r['id']]=(dict(zone=receipt['zone'],id=receipt['id']) if receipt.get('confirmed') is True else None)
                elif not receipt.get('op') and r['detail'].startswith(('DNSPod · 新增\n','DNSPod · 修改\n')):
                    dns_targets[r['id']]=dict(approval=r['subject'][4:],detail_hash=hashlib.sha256(r['detail'].encode()).hexdigest())
            if len(queue)==10:break
        messages=queue
        if dns_targets:
            from .operations import dns_notice_states
            states=await dns_notice_states({event:target for event,target in dns_targets.items() if target})
            for row in queue:
                if row['event'] in dns_targets and states.get(row['event'])=='missing':
                    w.db.execute('UPDATE events SET notify=0 WHERE id=? AND t=? AND status=?',
                                 (row['event'],row['ts'],row['status']))
            # A local change may have superseded a notice while the DNSPod read was in flight.
            queue=[row for row in queue if w.db.execute('SELECT 1 FROM events WHERE id=? AND t=? AND status=? AND notify=1',
                                                        (row['event'],row['ts'],row['status'])).fetchone()]
            messages=[]
            for row in queue:
                if row['event'] in dns_targets and states.get(row['event'])!='present':
                    # Retain the original event version and message ID for acknowledgement and retry.
                    original,_,receipt=row['detail'].rpartition('\n')
                    receipt_summary=receipt.partition('。')[0]
                    if receipt_summary.startswith('DNSPod 已受理，记录 ID '):original+='\n'+receipt_summary+'。'
                    row=dict(row,status='需核实',title=row['title'].removesuffix(' · 等待传播')+' · 需核实',
                             detail='当前 DNSPod 记录状态未能核实。以下为原操作记录。\n'+original)
                messages.append(row)
        attention=w.workbench()
        verified={x['id']+'.'+x['run_id']+'.'+str(x['attempt'])+'.':x['detail'] for x in w.get('tasks',[]) if x.get('reason')=='log_evidence' and x.get('status')=='success'}
        ack=await self.desk.call('sync',messages=messages,attention=attention,verified=verified)
        if isinstance(ack,dict) and 'nags' in ack:w.put('nag_list',ack['nags'])
        for row in queue:
            w.db.execute('UPDATE events SET notify=0 WHERE id=? AND t=? AND status=?',
                         (row['event'],row['ts'],row['status']))
        w.put('last_sync',w.now())

async def main():
    os.umask(0o077)
    path=Path('/agent')
    config=json.loads((path/'config.json').read_text())
    bridge=Path('/codex')
    routes=Path('/routes.json')
    service=Service(path,Path('/link'),config['tokens'],config['user'],config['zone'],
                    bridge=bridge if bridge.is_dir() else None,
                    routes=json.loads(routes.read_text()) if routes.is_file() else None)
    stop=asyncio.Event()
    for sig in (signal.SIGINT,signal.SIGTERM):asyncio.get_running_loop().add_signal_handler(sig,stop.set)
    await service.start(port=config.get('port',8791))
    try:await stop.wait()
    finally:await service.close()

if __name__=='__main__':asyncio.run(main())
