"""Private, narrow MyDesk tool bridge. Only filesystem sockets carry business commands."""
import asyncio
import os
import re
import sqlite3
from datetime import datetime,timezone
from pathlib import Path
from uuid import uuid4

import aiohttp
from aiohttp import web

from .assistant_reminders import _reschedule
from .domain import instant, stamp
from .runtime import now_utc

COMMANDS={'wxstep/submit','wxstep/plan/resume','wxstep/plan/stop','reminder/edit',
          'reminder/nag','reminder/create','reminder/repeat','reminder/action'}

class Unavailable(ValueError):
    pass

async def rpc(path,body,timeout=54):
    try:
        async with aiohttp.ClientSession(connector=aiohttp.UnixConnector(path=str(path)),
                timeout=aiohttp.ClientTimeout(total=timeout)) as session:
            async with session.post('http://localhost/rpc',json=body) as res:
                if res.status==400:
                    raise ValueError((await res.json())['error'])
                if res.status!=200:raise Unavailable('助手暂不可用，请稍后重试')
                return await res.json()
    except (aiohttp.ClientError,OSError,TimeoutError):
        raise Unavailable('助手连接暂不可用，请稍后重试') from None

async def socket_server(path,handler):
    async def process(request):
        try:
            data=await request.json()
            if not isinstance(data,dict):raise ValueError('请求内容无效')
            return web.json_response(await handler(data))
        except ValueError as err:
            return web.json_response({'error':str(err)},status=503 if isinstance(err,Unavailable) else 400)
        except (TypeError,KeyError,AttributeError):
            return web.json_response({'error':'参数不完整'},status=400)
    webapp=web.Application(client_max_size=1024*1024)
    webapp.router.add_post('/rpc',process)
    runner=web.AppRunner(webapp,access_log=None)
    await runner.setup()
    await web.UnixSite(runner,str(path)).start()
    path.chmod(0o600)
    return runner

def receive(inbox,msg):
    with inbox.desk.connect() as db:
        db.execute('BEGIN IMMEDIATE')
        key=msg['id']
        if not re.fullmatch('[a-f0-9]{64}',key):raise ValueError('通知编号无效')
        if db.execute('SELECT 1 FROM closed_decisions WHERE k=?',(key,)).fetchone():return False
        title=msg['title'][:100]
        now=now_utc()
        mid=uuid4().hex
        added=db.execute('INSERT OR IGNORE INTO inbox_messages(id,source_id,source_name,title,body,msg_type,received_at,idempotency_key) '
                         'VALUES (?,?,?,?,?,?,?,?)',(mid,'00000000000000000000000000000001','MyAgent',title,
                            title+'\n'+msg['detail'][:4000],'text',stamp(now),key)).rowcount
        if added:
            db.execute('INSERT INTO inbox_dispatch VALUES (?,?,NULL)',(mid,stamp(now)))
            inbox._prune(db,now)
    return bool(added)

class DeskTools:
    def __init__(self,rt):
        self.rt=rt

    async def __call__(self,data):
        op=data['op']
        rt=self.rt
        if op=='condition_tasks':
            return await asyncio.to_thread(rt.desk.conditions.list,data.get('id'))
        if op in ('condition_preview','condition_apply'):
            return await asyncio.to_thread(rt.desk.conditions.manage,data['params'],now_utc(),
                                           rt.config.get('timezone','Asia/Shanghai'),op=='condition_preview',data.get('expected'))
        if op=='archive_decisions':
            changed=await asyncio.to_thread(rt.inbox.settle,data['keys'],now_utc())
            active=getattr(rt,'agent_attention',[])
            current=[event for event in active if event.get('notification_key') not in data['keys']]
            if current!=active:rt.agent_attention=current
            if changed or current!=active:await rt.publish()
            return dict(ok=True,archived=changed)
        if op=='snapshot':
            if data.get('refresh') and not rt.feed_lock.locked():
                await rt.refresh(force=True)
            state=await rt.snapshot()
            return {k:state[k] for k in ('reminders','wxstep','wxstep_plan','tasks','timezone','inbox',
                                         'attention','feeds','configured') if k in state}
        if op=='tasks':
            from .recovery import diagnostics
            return await diagnostics(rt)
        if op=='evidence':
            from .investigation import evidence
            return await evidence(rt,data['id'],data['run_id'],data['attempt'])
        if op=='retry':
            from .recovery import retry_task
            return await retry_task(rt,data['id'],data['run_id'],data['attempt'])
        if op=='sync':
            changed=False
            for msg in data.get('messages',[])[:10]:
                changed=await asyncio.to_thread(receive,rt.inbox,msg) or changed
            items=data.get('attention',[])[:12]
            def correlate():
                # Only send the inbox id to clients. Match immutable event versions, never titles.
                with rt.desk.connect() as db:
                    result=[]
                    for event in items:
                        entry=dict(event)
                        token=entry.get('notification_key')
                        if token:
                            if db.execute('SELECT 1 FROM closed_decisions WHERE k=?',(token,)).fetchone():continue
                            row=db.execute("SELECT id FROM inbox_messages WHERE source_id='00000000000000000000000000000001' AND idempotency_key=?",(token,)).fetchone()
                            if row:entry['notice_id']=row[0]
                        result.append(entry)
                    return result
            if any(e.get('notification_key') for e in items):items=await asyncio.to_thread(correlate)
            verified=data.get('verified',{})
            if verified!=getattr(rt,'agent_verified',{}):
                rt.agent_verified=verified
                changed=True
            if changed or items!=getattr(rt,'agent_attention',[]):
                rt.agent_attention=items
                await rt.publish()
            def active_nags():
                with rt.desk.connect() as db:
                    return [dict(r) for r in db.execute("SELECT r.title,n.minutes AS nag_minutes FROM reminder_nag n JOIN reminders r ON r.id=n.reminder_id WHERE r.status IN ('pending','snoozed') ORDER BY r.remind_at LIMIT 50")]
            return {'ok':True,'nags':await asyncio.to_thread(active_nags)}
        if op=='mail_window':
            from .dsh_mail import inbox_window
            return await inbox_window(rt,data['days'])
        if op=='mail_read':
            from .dsh_mail import read_one
            return await read_one(rt,data['account'],data['uid'],data['validity'])
        if op=='mail':
            result=await rt.mail_detail(data['account'],data['uid'])
            return {'body':result['body'][:6000],'truncated':result.get('truncated',False) or len(result['body'])>6000}
        if op=='command' and data['action'] in COMMANDS:
            return await rt.command(data['action'],data['payload'],instant(data['now']) if data.get('now') else None)
        if op=='reschedule':
            result=await asyncio.to_thread(_reschedule,rt.desk,data['row'],instant(data['when']),now_utc())
            await rt.publish()
            return result
        if op=='steps':
            key=data['method']
            if key=='snapshot':return await rt.steps_db(key)
            if key=='habitual_steps':return await rt.steps_db(key,data['user'])
            if key=='start_timed':
                now=now_utc()
                result=await rt.steps_db(key,data['start'],data['target'],data['minutes'],now,rt.config,
                                         data.get('replacing'),data['user'])
                await rt.advance_steps(now)
                await rt.publish()
                return result
        raise ValueError('未开放此操作')

class RemoteDesk:
    def __init__(self,path,zone,github=True):
        self.path=path
        self.config={'timezone':zone}
        self.github=github

    async def call(self,op,**fields):
        return await rpc(self.path,dict(op=op,**fields),timeout=15 if op in ('tasks','sync','snapshot') else 47)

    async def snapshot(self,*_):
        return await self.call('snapshot')

    async def steps_db(self,method,*args):
        kw={}
        if method=='start_timed':
            start,target,minutes,_,_,replacing,user=args
            kw=dict(start=start,target=target,minutes=minutes,replacing=replacing,user=user)
        elif method=='habitual_steps':kw=dict(user=args[0])
        return await self.call('steps',method=method,**kw)

    async def command(self,action,payload,now=None):
        if action=='sync/all':return await self.call('snapshot',refresh=True)
        return await self.call('command',action=action,payload=payload,now=stamp(now) if now else None)

    async def mail_detail(self,account,uid):
        return await self.call('mail',account=account,uid=uid)

    async def reschedule(self,row,when,local):
        return await self.call('reschedule',row=row,when=stamp(when))

    async def publish(self):
        # Mutations publish in MyDesk, before acknowledging the request.
        return None

    async def advance_steps(self,now):
        # start_timed takes ownership of dispatch on the MyDesk side.
        return None
