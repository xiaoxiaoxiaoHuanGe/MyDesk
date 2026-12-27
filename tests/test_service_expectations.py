"""Service expectations and verified silent replies. No production calls."""
import asyncio
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import AsyncMock, patch
from uuid import uuid4

from mydesk.steward import Watch
from mydesk.steward_chat import Operator
from mydesk.dsh_engine import Engine
from mydesk.codex_transport import run_native


class Expectations(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.now = 1800000000
        self.w = self.create_watch()
        self.w.put('mode', 'managed')
        self.name = 'demo-web'
        self.key = 'service.beijing.' + self.name

    def create_watch(self):
        w = Watch(self.root, {'beijing':'local', 'la':'remote'}, clock=lambda:self.now)
        self.addCleanup(w.db.close)
        return w

    def sample(self, state, host='beijing', name=None, kind='docker', allowed=False, **extra):
        self.now += 60
        name = name or self.name
        status = {'running':'up','active':'up','failed':'down','restarting':'down'}.get(state,'unknown')
        rows = [] if not state else [dict(kind=kind,name=name,state=state,status=status)]
        return self.w.report(self.w.tokens[host],dict(id=host,timestamp=self.now,metrics={},
            services=rows,allowed_services=[name] if allowed else [],**extra))['commands']

    def set_rule(self, expected='stopped', **kwargs):
        return self.w.manage(dict(op='service_expectation',host='beijing',name=self.name,
                                  kind='docker',expected=expected) | kwargs)['service_rules'][0]

    def test_migration_restart_rearm_and_no_false_recovery(self):
        self.sample('running')
        for _ in range(3): self.sample('exited')
        old = self.w.current(self.key)
        self.assertIsNotNone(old)
        rule = self.set_rule()
        self.assertEqual('match',rule['status'])
        self.assertIsNone(self.w.current(self.key))
        self.assertEqual(0,self.w.db.execute('SELECT notify FROM events WHERE id=?',(old['id'],)).fetchone()[0])
        self.assertFalse(self.w.get('stopped:'+self.key))
        self.assertEqual(1,self.w.db.execute('SELECT count(*) FROM archive_queue').fetchone()[0])
        self.w = self.create_watch()
        self.w.put('notify_level','all')
        self.assertEqual(rule['id'],self.set_rule()['id'])
        for _ in range(5): self.assertFalse(self.sample('exited'))
        self.assertIsNone(self.w.current(self.key))
        self.assertIn('已停止',self.w.hosts()[0]['detail'])
        self.assertFalse(self.sample('running'))
        event=self.w.current(self.key)
        self.assertEqual((1,0,'意外启动'),(event['notify'],event['approval'],event['status']))
        self.w.db.execute('UPDATE events SET notify=0 WHERE id=?',(event['id'],))
        self.sample('running')
        self.assertEqual(0,self.w.current(self.key)['notify'])
        self.sample(None)
        self.assertEqual('unknown',self.w.manage({})['service_rules'][0]['status'])
        self.assertIsNotNone(self.w.current(self.key))
        self.sample('exited')
        self.assertIsNone(self.w.current(self.key))
        self.assertEqual(0,self.w.db.execute('SELECT count(*) FROM events WHERE notify=1').fetchone()[0])
        self.sample('running')
        self.assertNotEqual(event['id'],self.w.current(self.key)['id'])
        self.assertEqual(1,self.w.current(self.key)['notify'])

    def test_host_isolation_and_rule_version_guard(self):
        self.sample('exited')
        old=self.set_rule()
        self.sample('running',host='la')
        self.assertIsNone(self.w.current('service.la.'+self.name))
        self.assertIsNone(self.w.current(self.key))
        new=self.w.manage(dict(op='service_expectation',id=old['id'],expected='running'))['service_rules'][0]
        self.assertNotEqual(new['id'],old['id'])
        with self.assertRaises(ValueError):
            self.w.manage(dict(op='service_expectation',id=old['id'],expected='default'))
        for _ in range(3): self.sample('exited')
        self.assertIsNotNone(self.w.current(self.key))
        self.assertFalse(self.w.manage(dict(op='service_expectation',id=new['id'],expected='default'))['service_rules'])
        self.assertIsNone(self.w.current(self.key))

    def test_systemd_expected_stop_revokes_recovery(self):
        name='backup-test.service'
        key='service.la.'+name
        def send(state):
            return self.sample(state,'la',name,'systemd',True)
        send('inactive')
        self.w.put('allow:'+key,True)
        rule=self.set_rule(host='la',name=name,kind='systemd')
        self.assertEqual('match',rule['status'])
        self.assertFalse(self.w.get('allow:'+key))
        with self.assertRaises(ValueError):
            self.w.manage(dict(op='policy',id=key,enabled=True))
        for _ in range(4): self.assertFalse(send('active'))
        self.assertEqual('意外启动',self.w.current(key)['status'])
        self.assertFalse(send('inactive'))
        self.assertIsNone(self.w.current(key))
        self.assertFalse(self.w.get('allow:'+key))

    def test_unsupported_ambiguous_and_stale_evidence(self):
        self.sample('exited')
        for p in [dict(name='demo'),dict(kind='systemd'),dict(host='missing'),dict(name='*'),dict(expected='anything')]:
            with self.assertRaises(ValueError): self.set_rule(**p)
        self.now+=260
        with self.assertRaises(ValueError): self.set_rule()
        self.sample('exited',inventory_status='stale')
        with self.assertRaises(ValueError): self.set_rule()
        self.assertFalse(self.w.manage({})['service_rules'])

    def test_first_sample_never_restarts_an_intentionally_stopped_service(self):
        self.sample('running')
        self.set_rule()
        self.assertEqual('意外启动',self.w.current(self.key)['status'])
        self.sample('exited')
        self.assertIsNone(self.w.current(self.key))
        self.assertFalse(self.w.get('stopped:'+self.key))


class QuietWire:
    def __init__(self,status='completed'):
        self.queue=[]
        self.status=status
        self.ready=False

    async def send_json(self,msg):
        m=msg.get('method')
        if not m:return
        if m=='initialized':return
        if m=='thread/resume':m='thread/start'
        result={'initialize':{},'thread/start':{'thread':{'id':'t'}},'turn/start':{'turn':{'id':'r'}}}[m]
        self.queue.append({'id':msg['id'],'result':result})
        if m=='turn/start':
            self.queue.extend([
                dict(method='item/completed',params=dict(threadId='t',turnId='r',item=dict(type='agentMessage',phase='final_answer',text=''))),
                dict(method='turn/completed',params=dict(threadId='t',turn=dict(id='r',status=self.status)))])

    async def receive_json(self,timeout):
        if not self.ready:
            self.ready=True
            return {'cwd':'/sessions'}
        return self.queue.pop(0)


class SilentChat(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root=Path(tmp.name)
        self.now=1800000000
        self.w=Watch(root,{'beijing':'local'},clock=lambda:self.now)
        self.addCleanup(self.w.db.close)
        self.w.report('local',dict(id='beijing',timestamp=self.now,metrics={},services=[
            dict(kind='docker',name='demo',state='exited',status='unknown')]))
        rt=AsyncMock()
        rt.config={'timezone':'Asia/Shanghai'}
        self.op=Operator(rt,root,self.w)
        self.op.store.save('me',dict(model='model-a',proxy='',api_key='not-real',base_url='https://api.openai.com/v1'))
        self.engine=Engine(self.op,'me',root)
        self.addAsyncCleanup(self.engine.close)
        self.params=dict(host='beijing',kind='docker',name='demo',expected='stopped')
        self.text='帮我检查北京 demo，停止是正常的，正常不用通知我'

    async def job(self,run,text=None,voice=False):
        with patch('mydesk.dsh_engine.run_harness',side_effect=run),patch('mydesk.agent_voice.interpret',AsyncMock(return_value=(self.text,''))):
            d=dict(request_id=uuid4().hex,provider='openai')
            if voice:d.update(audio='MTIzNGZ0eXA=',voice_seconds=3)
            else:d.update(text=text or self.text)
            first=await self.engine.request('start',d)
            for _ in range(100):
                result=self.engine.status(first['request_id'])
                if result['state'] not in ('queued','running'):return result
                await asyncio.sleep(.02)
            self.fail('agent timeout')

    async def test_explicit_silent_success_and_real_empty_failure(self):
        async def run(path,task,cfg,provider,tools,meter,progress,router,**kwargs):
            for status in ('completed','failed'):
                with self.assertRaises(ValueError):
                    await run_native(QuietWire(status),task,cfg,tools,progress,None,None,[])
            await tools.invoke('complete_silently',self.params)
            with self.assertRaises(ValueError):
                await run_native(QuietWire('failed'),task,cfg,tools,progress,None,None,[])
            return await run_native(QuietWire(),task,cfg,tools,progress,None,None,[])
        result=await self.job(run,voice=True)
        self.assertEqual(('done','silent',''),(result['state'],result['outcome'],result['reply']))
        report=self.op.store.history('me',result['session_id'])['messages'][-1]
        self.assertEqual('silent',report['outcome'])
        self.assertIn('已停止',report['evidence'])
        self.assertFalse(self.w.manage({})['service_rules'])
        self.assertFalse(self.w.db.execute('SELECT id FROM events WHERE notify=1').fetchone())

    async def test_explicit_rule_is_saved_not_a_global_preference(self):
        async def run(path,task,cfg,provider,tools,*args,**kwargs):
            await tools.invoke('service_expectation',self.params)
            return '已提交'
        result=await self.job(run,'以后北京服务器的 demo 停止才正常，只有启动时才告警')
        self.assertEqual(result['state'],'done',result)
        self.assertTrue(result['changed'])
        self.assertEqual('match',self.w.manage({})['service_rules'][0]['status'])
        self.assertIsNone(self.w.get('notify_level'))

    async def test_unverified_or_unrequested_silence_fails_closed(self):
        async def run(path,task,cfg,provider,tools,*args,**kwargs):
            with self.assertRaises(ValueError):
                await tools.invoke('complete_silently',dict(self.params,expected='running'))
            with self.assertRaises(ValueError):
                await tools.invoke('complete_silently',self.params)
            return '已停止'
        result=await self.job(run,'查询北京 demo 的状态')
        self.assertEqual('done',result['state'])

    async def test_real_warning_wording_does_not_mark_a_successful_check_blocked(self):
        self.w.manage(dict(op='service_expectation',**self.params))
        self.now+=60
        self.w.report('local',dict(id='beijing',timestamp=self.now,metrics={},services=[
            dict(kind='docker',name='demo',state='running',status='up')]))
        async def run(path,task,cfg,provider,tools,*args,**kwargs):
            with self.assertRaises(ValueError):
                await tools.invoke('complete_silently',self.params)
            self.assertIsNone(tools.silent_check)
            return '北京服务器上的 Docker 容器 demo 正在运行。已核实，未执行启停操作。'
        result=await self.job(run)
        self.assertEqual(('done','answered'),(result['state'],result['outcome']))
        self.assertIn('正在运行',result['evidence'])
        self.assertIn('正在运行',result['reply'])
        self.assertFalse(result['changed'])
        self.assertEqual(1,self.w.current('service.beijing.demo')['notify'])

    async def test_repeated_rule_needs_no_second_approval(self):
        rule=self.w.manage(dict(op='service_expectation',**self.params))['service_rules'][0]
        async def run(path,task,cfg,provider,tools,*args,**kwargs):
            await tools.invoke('service_expectation',self.params)
            return '检查规则'
        result=await self.job(run,'请确认北京 demo 以后保持停止，只有启动才告警')
        self.assertEqual(('done','verified'),(result['state'],result['outcome']))
        self.assertFalse(result['changed'])
        self.assertEqual(rule['id'],self.w.manage({})['service_rules'][0]['id'])

    async def test_mismatch_after_new_sample_never_becomes_silent(self):
        async def run(path,task,cfg,provider,tools,*args,**kwargs):
            await tools.invoke('complete_silently',self.params)
            self.now+=60
            self.w.report('local',dict(id='beijing',timestamp=self.now,metrics={},services=[
                dict(kind='docker',name='demo',state='running',status='up')]))
            return ''
        result=await self.job(run)
        self.assertNotEqual('silent',result['outcome'])
        self.assertIn('正在运行',result['reply'])
