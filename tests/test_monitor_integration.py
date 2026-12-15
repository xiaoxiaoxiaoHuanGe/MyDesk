import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import AsyncMock, patch, MagicMock

from aiohttp.test_utils import TestClient, TestServer
from mydesk.app import create_app, STATE
from mydesk.runtime import Runtime
from mydesk.domain import Desk
from mydesk import providers


class MonitoringTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path=Path(temp.name)
        self.now=datetime.now(timezone.utc)

    async def test_authenticated_enrollment_only_and_independent_heartbeats(self):
        app=create_app(self.path,scheduling=False,trusted_proxies=('127.0.0.1',))
        async with TestClient(TestServer(app)) as c:
            https={'X-Forwarded-Proto':'https'}
            self.assertEqual((await c.post('/api/agent/issue',json={},headers=https)).status,401)
            resp=await c.get('/api/agent/install.sh',headers=https)
            self.assertEqual(resp.status,200)
            script=await resp.text()
            self.assertIn('/api/agent/report',script)
            await c.post('/api/login',json=json.loads((self.path/'local-access.json').read_text()))
            csrf=(await (await c.get('/api/session')).json())['csrf']
            auth={**https,'X-MyDesk-CSRF':csrf}
            rt=app[STATE]['runtime']
            sources={'local1':dict(provider='local',name='北京',enabled=True,ip='192.0.2.4'),
                     'la':dict(provider='agent',name='美国',enabled=True,ip='192.0.2.6')}
            settings=await c.put('/api/settings',json={'server_sources':sources},headers=auth)
            self.assertEqual(settings.status,200)
            self.assertFalse((await (await c.get('/api/settings')).json())['capabilities']['agent_monitor'])
            self.assertTrue((await (await c.get('/api/settings',headers=https)).json())['capabilities']['agent_monitor'])
            self.assertEqual((await c.post('/api/agent/issue',headers=https,json={'id':'la'})).status,403)
            issue=await c.post('/api/agent/issue',headers=auth,json={'id':'la'})
            code=(await issue.json())['code']
            one_time={'Authorization':'Bearer '+code}
            self.assertGreaterEqual((await c.post('/api/agent/enroll',headers=one_time)).status,400)
            enrollment=await c.post('/api/agent/enroll',headers={**https,**one_time})
            token=(await enrollment.json())['token']
            self.assertEqual((await c.post('/api/agent/enroll',headers={**https,**one_time})).status,401)
            sample=dict(status='up',cpu=3.1,ram=30,disk=18,load=[0,.1,.2],uptime=100)
            with patch('mydesk.runtime.poll_host_metrics',new=AsyncMock(return_value=sample)):
                await rt.refresh(self.now)
            waiting=await rt.snapshot()
            self.assertEqual(len(waiting['feeds']['servers']['data']['items']),2)
            self.assertFalse(any(r['id']=='la' for r in waiting['attention']))
            body=dict(timestamp=int(self.now.timestamp()),metrics=sample)
            self.assertEqual((await c.post('/api/agent/report',headers=https,json=body)).status,401)
            headers={**https,'Authorization':'Bearer '+token}
            report=await c.post('/api/agent/report',json=body,headers=headers)
            self.assertEqual(report.status,200)
            self.assertEqual((await c.post('/api/agent/report',json=body,headers=headers)).status,409)
            current=await rt.snapshot()
            rows=current['feeds']['servers']['data']['items']
            self.assertEqual([(r['provider'],r['ip'],r['status']) for r in rows],
                             [('local','192.0.2.4','up'),('agent','192.0.2.6','up')])
            self.assertNotIn(token,str(current))
            self.assertNotIn(code,str(current))
            self.assertTrue((await rt.command('service/check',{'kind':'servers','id':'la'}))['connected'])
            # Login and provisioning may take several seconds. Liveness starts
            # at the server's receipt, not at the beginning of the test.
            received=datetime.fromisoformat((await report.json())['received_at'])
            before=await rt.snapshot(received+timedelta(seconds=179))
            self.assertFalse(any(r['id']=='la' for r in before['attention']))
            later=await rt.snapshot(received+timedelta(seconds=180))
            self.assertEqual([r['id'] for r in later['attention'] if r['kind']=='server'],['la'])
            self.assertEqual(later['feeds']['servers']['data']['items'][1]['cpu'],3.1)
            body['timestamp']+=1
            self.assertEqual((await c.post('/api/agent/report',headers=headers,json=body)).status,200)
            self.assertEqual((await rt.snapshot())['feeds']['servers']['data']['items'][1]['status'],'up')

    async def test_next_quote_persists_until_next_day_and_failure_preserves_text(self):
        rt=Runtime(Desk(self.path/'quotes.sqlite3'),{'timezone':'Asia/Shanghai'},None,None)
        rt.desk.set_feed('daily_quote',dict(text='旧句'),self.now)
        with patch('mydesk.runtime.next_quote',new=AsyncMock(return_value=dict(text='新句'))) as fetch:
            await rt.command('quote/next',{},self.now)
            fetch.assert_awaited_once_with(None,'旧句')
        with patch('mydesk.runtime.next_quote',new=AsyncMock(side_effect=OSError('private'))):
            with self.assertRaisesRegex(ValueError,'一言'):
                await rt.command('quote/next',{},self.now)
        with patch('mydesk.runtime.poll_quote',new=AsyncMock()) as daily:
            await rt.refresh_quote(self.now)
            daily.assert_not_awaited()
        self.assertEqual((await rt.snapshot(self.now))['daily_quote']['text'],'新句')

    async def test_https_probe_is_independent_of_icmp_and_does_not_follow_redirects(self):
        session=MagicMock()
        response=session.get.return_value.__aenter__.return_value
        response.text=AsyncMock(return_value='192.0.2.4')
        response.status=200
        config={'nodes':[{'name':'nav','host':'nav.example.com','method':'https'}],'probes':[]}
        with patch('mydesk.providers.ping_node',new=AsyncMock(return_value={'online':False})) as ping:
            node=(await providers.poll_network(session,config))['nodes'][0]
            self.assertTrue(node['online'])
            self.assertEqual(node['method'],'https')
            ping.assert_not_awaited()
            self.assertEqual(session.get.call_args.args[0],'https://nav.example.com/')
            self.assertFalse(session.get.call_args.kwargs['allow_redirects'])
            response.status=503
            result=(await providers.poll_network(session,config))['nodes'][0]
            self.assertFalse(result['online'])
            self.assertIn('503',result['error'])
