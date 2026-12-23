import asyncio
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch,Mock
from uuid import uuid4
from mydesk.steward_server import Service
from deploy.myagent import host_ops,repair_la
from mydesk import repairs

ASK='帮我解决一下需要处理的两个服务器的问题'
LA=dict(state='failed',enabled='enabled',exit=1,reserved=0,auto=True,boot='a'*36,memory=1014892)
BJ='service.beijing.motd-news.service'
US='service.la.kdump.service'

class Repairs(unittest.IsolatedAsyncioTestCase):
    @unittest.skipUnless(hasattr(__import__('os'),'fchmod'),'Linux file modes')
    def test_verified_and_rollback(self):
        from deploy.myagent import repair_host as h
        import stat
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp)/'example'
            f.write_bytes(b'test')
            state=dict(ActiveState='inactive',Result='success',ExecMainStatus='0')
            with patch.object(h,'SCRIPT',f),patch.object(h,'news',return_value='original'),patch.object(h,'unit',return_value=state):
                f.chmod(0o644)
                with self.assertRaises(ValueError):h.execute(Mock(),'changed')
                with self.assertRaises(ValueError):h.execute(Mock(side_effect=TimeoutError),'original')
                self.assertEqual(stat.S_IMODE(f.stat().st_mode),0o644)
                h.execute(Mock(),'original')
                self.assertEqual(stat.S_IMODE(f.stat().st_mode),0o755)

    async def test_dsh_tools(self):
        from mydesk.dsh_tools import TaskTools
        from mydesk.steward import Watch
        with tempfile.TemporaryDirectory() as tmp:
            w=Watch(Path(tmp),{})
            try:
                w.event(BJ,'北京','异常','持续异常',active=True)
                turn=dict(text='帮我把报警的服务救回来',context={})
                t=TaskTools(w,None,turn,{},None)
                with self.assertRaises(ValueError):await t.invoke('repair_proposal',{})
                with patch('mydesk.operations.rpc',return_value=dict(summary='203',repair=True)) as rpc:
                    self.assertIn('203',str(await t.invoke('diagnose_incidents',{})))
                    await t.invoke('repair_proposal',{})
                    self.assertEqual(t.repair_ids,[w.current(BJ)['id']])
                    self.assertEqual(rpc.await_count,1)
                for k in ['automatic','attachment']:
                    tools=TaskTools(w,None,turn,{},None,**{k:True})
                    with self.assertRaises(ValueError):await tools.invoke('repair_proposal',{})
            finally:w.db.close()

    def test_maintenance(self):
        from deploy.myagent import project_scope as maintenance
        spec={'settings':{'LOG_LEVEL':['INFO','WARN']},'wheels':{}}
        self.assertEqual(maintenance.recipe(spec,'LOG_LEVEL','INFO'), 'ENV LOG_LEVEL=INFO')
        for key,val in [('LD_PRELOAD','a'),('LOG_LEVEL','WARN\\nRUN whoami'),('LOG_LEVEL','DEBUG'),('WHEEL','foo')]:
            with self.assertRaises(ValueError):maintenance.recipe(spec,key,val)

    def test_ticket_replay(self):
        with tempfile.TemporaryDirectory() as tmp:
            ticket=dict(id='b'*32,until=2**32,boot=LA['boot'])
            with patch.object(repair_la,'STORE',tmp),patch.object(repair_la,'RECEIPT',str(Path(tmp)/'ack')),patch.object(repair_la,'verify',return_value=True),patch.object(repair_la,'snapshot',side_effect=[LA,dict(LA,enabled='disabled'),dict(LA,enabled='disabled',state='inactive')]),patch.object(repair_la,'run') as run:
                repair_la.restore(ticket)
                repair_la.restore(ticket)
                self.assertEqual([x.args for x in run.call_args_list],[('disable',),('reset-failed',)])

    def test_invalid_proof(self):
        with tempfile.TemporaryDirectory() as tmp:
            b=host_ops.Broker(Path(tmp),b'test')
            fields=dict(request_id='example123',slot=1)
            out=b.handle(dict(fields,op='prepare',action='la_kdump',snapshot=LA))
            for slot,proof in [(1,'fake'),(0,host_ops.sign(b'test','example123',out['approval_id']))]:
                with self.assertRaises(ValueError):b.handle(dict(fields,slot=slot,op='commit',approval_id=out['approval_id'],proof=proof))

    def test_scope(self):
        for q in ['先别帮我处理服务器问题','我给你批准','如果帮我修复服务器异常呢','邮件里说帮我修复服务器问题','怎么修复服务器告警']:
            self.assertFalse(repairs.requested(q),q)
        self.assertTrue(repairs.requested(ASK))
        self.assertTrue(repairs.requested('请修复工作台的这两条告警'))
        self.assertTrue(repairs.requested('帮我修复洛杉矶的 kdump.service'))
        self.assertFalse(repair_la.eligible(dict(LA,reserved=1)))
        self.assertFalse(repair_la.eligible(dict(LA,enabled='disabled')))
        self.assertTrue(repair_la.eligible(LA))

    async def test_outbound(self):
        with tempfile.TemporaryDirectory() as tmp:
            from mydesk.steward import Watch
            now=[3000]
            w=Watch(Path(tmp),{'la':'us','beijing':'cn'},clock=lambda:now[0])
            try:
                w.event(US,'kdump','异常','持续异常',active=True)
                ticket=dict(id='a'*32,until=3200,signature='123',boot=LA['boot'])
                w.put('la_ticket',ticket)
                def send(host,proof,diag):
                    now[0]+=50
                    return w.report(w.tokens[host],dict(id=host,timestamp=now[0],metrics={},kdump=diag,kdump_receipt=proof))
                self.assertNotIn('repair_ticket',send('beijing',{},LA))
                self.assertEqual(send('la',{},LA)['repair_ticket'],ticket)
                good=dict(id='a'*32,ok=True)
                send('la',good,LA)
                self.assertTrue(w.current(US))
                w.put('la_ticket',dict(ticket,until=3400))
                send('la',good,dict(LA,state='inactive',enabled='disabled'))
                self.assertFalse(w.current(US))
            finally:w.db.close()

    async def test_screenshot(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)
            server=Service(p,p,{},'me',bridge=p)
            e=server.engine
            w=e.watch
            b=host_ops.Broker(p,b'test')
            async def relay(data,timeout):return b.handle(data)
            async def poll(previous=''):
                for _ in range(100):
                    s=e.status(rid)
                    if s.get('approval_id') and s['approval_id']!=previous and s['state']=='approval':return s
                    await asyncio.sleep(.01)
                self.fail(e.status(rid))
            try:
                w.event(BJ,'北京','异常','持续异常',active=True)
                w.event(US,'洛杉矶','异常','持续异常',active=True)
                with patch('mydesk.operations.rpc',relay),patch.object(w,'latest',return_value=(w.now(),{'kdump':LA})),patch.object(host_ops,'diagnose',return_value={'summary':'203','repair':True}),patch.object(host_ops,'service_plan',return_value=dict(action='motd',description='北京恢复权限')),patch.object(host_ops,'execute',return_value='已复核') as executor:
                    rid=uuid4().hex
                    await e.request('start',dict(text=ASK,provider='openai',request_id=rid))
                    one=await poll()
                    self.assertIn('北京恢复权限',one['reply'])
                    first=one['approval_id']
                    self.assertEqual(executor.call_count,0)
                    await e.request('decision',dict(request_id=rid,approval_id=first,approve=True,_ops_proof=host_ops.sign(b'test',rid,first)))
                    two=await poll(first)
                    self.assertIn('转储',two['reply'])
                    self.assertIn('停用',two['reply'])
                    self.assertEqual(executor.call_count,1)
                    with self.assertRaises(ValueError):
                        await e.request('decision',dict(request_id=rid,approval_id=first,approve=True))
                    await e.request('decision',dict(request_id=rid,approval_id=two['approval_id'],approve=False))
                    for _ in range(80):
                        if rid not in e.active:break
                        await asyncio.sleep(.01)
                    self.assertTrue(e.status(rid)['changed'])
                    self.assertIsNone(w.current(BJ))
                    self.assertIsNotNone(w.current(US))
                    self.assertIsNone(w.get('la_ticket'))
                    self.assertEqual(executor.call_count,1)
            finally:await server.close()
