"""End-to-end and policy tests for the standalone MyAgent service."""
import json
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch
from aiohttp.test_utils import TestClient, TestServer
from mydesk.app import create_app, STATE


class StewardTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base=Path(self.temp.name)
        self.now=int(time.time())

    def make(self):
        from mydesk.steward import Watch
        self.w=Watch(self.base,{'beijing':'a'*44, 'la':'b'*44},clock=lambda:self.now)
        self.addCleanup(self.w.db.close)
        self.report=dict(id='beijing',timestamp=self.now,metrics={'cpu':12,'ram':40,'disk':42},
                         services=[dict(name='demo.service',status='down')],sites=[],
                         allowed_services=['demo.service'],receipts=[])

    def sample(self):
        self.now+=60
        self.report['timestamp']=self.now
        return self.w.report('a'*44,self.report)['commands']

    async def test_source_and_time_validation(self):
        self.make()
        for token,ts in [('b'*44,self.now),('a'*44,self.now-300),('',self.now)]:
            with self.assertRaises(ValueError):
                self.w.report(token,dict(self.report,timestamp=ts))
        self.sample()
        with self.assertRaises(ValueError):self.w.report('a'*44,self.report)
        self.assertEqual(self.w.manage({})['hosts'][0]['status'],'up')
        self.now+=300
        self.assertEqual(self.w.manage({})['hosts'][0]['status'],'stale')
        self.assertNotIn('a'*44,json.dumps(self.w.manage({})))

    async def test_no_raw_keys_and_rollup(self):
        self.make()
        self.report.update(token='must-not-persist',backups={'desk':{'ok':False}})
        for i in range(3):
            self.report['metrics']['disk']=83+i
            self.sample()
        self.assertNotIn('must-not-persist',str(self.w.latest('beijing')))
        self.assertTrue(any('备份' in r['title'] for r in self.w.events()))
        recent=self.now
        self.now+=8*86400
        self.w.maintenance()
        self.assertEqual(self.w.history('beijing',recent-400,recent+3600)['disk']['peak'],85)
        self.assertEqual(self.w.latest('beijing')[0],0)

    async def test_change_history_and_missing_sites(self):
        self.make()
        self.report['services']=[dict(name='site',kind='docker',status='up',version='1.0',restarts=0)]
        self.report['sites']=[dict(name='nav',status='up',latency_ms=34)]
        self.sample()
        self.report['services'][0].update(version='1.1',restarts=1)
        self.report['sites'][0].update(status='down')
        self.sample()
        self.assertTrue(any('1.1' in r['detail'] and 'site' in r['title'] for r in self.w.events()))
        self.assertFalse(any('nav' in r['title'] for r in self.w.events()))
        self.sample()
        self.sample()
        self.assertEqual(len([x for x in self.w.events() if 'nav' in x['title']]),1)

    async def test_notification_retry_and_no_duplicate(self):
        from mydesk.steward_server import Service
        svc=Service(self.base,self.base,{'la':'b'},'mydesk')
        self.addAsyncCleanup(svc.close)
        svc.w.manage(dict(op='settings',quiet_start='00:00',quiet_end='00:00',brief=False))
        svc.w.event('server','北京服务器','持续异常','待处理',active=True,notify=True)
        svc.desk.call=AsyncMock(side_effect=[[], ValueError('offline'),{},{}])
        with self.assertRaises(ValueError):await svc.tick()
        await svc.tick()
        await svc.tick()
        args=svc.desk.call.await_args_list
        self.assertEqual(args[1].kwargs['messages'],args[2].kwargs['messages'])
        self.assertFalse(args[3].kwargs['messages'])

    async def test_signed_webhook_is_only_a_refresh_hint(self):
        import hmac
        config=dict(owner='example',repo='calendar',ref='main',workflow='checkin.yml')
        app=create_app(self.base,scheduling=False)
        async with TestClient(TestServer(app)) as c:
            rt=app[STATE]['runtime']
            rt.config['github_tasks']={'x':config}
            rt.last_github_poll='before'
            body=json.dumps(dict(action='completed',repository=dict(full_name='example/calendar'),
                workflow_run=dict(path='.github/workflows/checkin.yml',head_branch='main'))).encode()
            path='/api/myagent/github'
            headers={'X-GitHub-Event':'workflow_run','X-GitHub-Delivery':'f656138a-300a-45f6-bfdc-866c03649368'}
            (self.base/'myagent-webhook.key').write_bytes(b'x'*40)
            self.assertEqual((await c.post(path,data=body,headers=headers)).status,403)
            self.assertEqual(rt.last_github_poll,'before')
            headers['X-Hub-Signature-256']='sha256='+hmac.new(b'x'*40,body,'sha256').hexdigest()
            self.assertEqual((await c.post(path,data=body,headers=headers)).status,202)
            self.assertIsNone(rt.last_github_poll)
            rt.last_github_poll='after'
            self.assertEqual((await c.post(path,data=body,headers=headers)).status,202)
            self.assertEqual(rt.last_github_poll,'after')

    async def test_safe_control(self):
        self.make()
        for _ in range(3):self.assertFalse(self.sample())
        state=self.w.manage({})
        event=next(x for x in state['events'] if x['approval'])
        self.w.manage({'op':'approve','id':event['id']})
        cmd=self.sample()
        self.assertEqual(len(cmd),1)
        self.assertEqual(cmd[0]['service'],'demo.service')
        self.assertFalse(self.sample())
        with self.assertRaises(ValueError):self.w.manage({'op':'approve','id':event['id']})
        self.report['services'][0]['status']='up'
        self.report['receipts']=[dict(id=cmd[0]['id'],status='success',message='ok')]
        self.sample()
        self.assertTrue(any('恢复' in e['status'] for e in self.w.manage({})['events']))

    async def test_pause_and_memory(self):
        self.make()
        self.sample()
        policy=self.w.manage({})['policies'][0]
        self.w.manage(dict(op='policy',id=policy['id'],enabled=True))
        self.w.manage(dict(op='settings',paused=True,brief=False,budget=1))
        for _ in range(4):self.assertFalse(self.sample())
        self.w.consume()
        with self.assertRaises(ValueError):self.w.consume()
        self.w.manage(dict(op='remember',text='导航就是 nav'))
        self.make()
        state=self.w.manage({})
        self.assertTrue(state['paused'])
        self.assertEqual(state['usage'],1)
        self.assertFalse(self.w.manage(dict(op='forget',id=state['memories'][0]['id']))['memories'])
        with self.assertRaises(ValueError):self.w.manage(dict(op='settings',brief_time='56:92'))
        with self.assertRaises(ValueError):self.w.manage(dict(op='policy',id='unknown',enabled=True))

    async def test_no_repeat_github(self):
        self.make()
        task=dict(id='github.demo',name='测试签到',status='failed',detail='连接超时',
                  run_id='41',attempt=1,retries=0,available=True,retryable=True)
        self.w.tasks([task])
        self.w.manage(dict(op='policy',id='github.demo',enabled=True))
        self.now+=130
        first=self.w.tasks([task])
        self.assertEqual(len(first),1)
        self.assertFalse(self.w.tasks([task]))
        self.now+=800
        self.assertFalse(self.w.tasks([task]))
        self.assertFalse(self.w.tasks([dict(task,status='auth',attempt=2)]))

    @unittest.skipUnless(__import__('os').name=='posix','Linux local sockets')
    async def test_service_round_trip(self):
        from mydesk.steward_server import Service
        d=self.base/'desk'
        link=d/'myagent-link'
        link.mkdir(parents=True)
        (link/'enabled').touch()
        service=Service(self.base/'agent',link,{'beijing':'a'*44},'mydesk')
        await service.start(background=False)
        self.addAsyncCleanup(service.close)
        async with TestClient(TestServer(create_app(d,scheduling=False))) as c:
            self.assertEqual((await c.post('/api/assistant/manage',json={})).status,401)
            self.assertEqual((await c.post('/api/myagent/node',json={})).status,403)
            login=await (await c.post('/api/login',json=json.loads((d/'local-access.json').read_text()))).json()
            headers={'X-MyDesk-CSRF':login['csrf']}
            async def call(action,body):
                resp=await c.post('/api/assistant/'+action,json=body,headers=headers)
                self.assertEqual(resp.status,200,await resp.text())
                return await resp.json()
            resp=await c.post('/api/myagent/node',headers={'Authorization':'Bearer '+'a'*44},json=dict(
                id='beijing',timestamp=self.now,metrics={'disk':42},services=[dict(name='web',status='up')],sites=[]))
            self.assertEqual(resp.status,200)
            self.assertTrue((await call('manage',{}))['online'])
            qry={'text':'北京服务器有哪些容器？','request_id':'test_request001'}
            result=await call('chat',qry)
            self.assertIn('web',result['reply'])
            self.assertIn('evidence',result)
            self.assertEqual(result,await call('chat',qry))
            self.assertIn('今天', (await call('chat',{'text':'今天有什么提醒','request_id':'test_request002'}))['reply'])
            await service.tick()
            self.assertTrue((await call('history',{}))['sessions'])
            self.assertEqual((await c.get('/api/myagent/health')).status,200)
            self.assertEqual((await c.post('/api/assistant/manage',json={})).status,403)
            self.assertEqual((await c.post('/api/internal/snapshot',json={},headers=headers)).status,404)
