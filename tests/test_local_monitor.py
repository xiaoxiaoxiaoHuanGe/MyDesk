"""Local server sources keep their identity without storing a panel credential."""
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import AsyncMock, patch

from aiohttp.test_utils import TestClient, TestServer

from mydesk.app import create_app
from mydesk.backup import Backups
from mydesk.config import Settings
from mydesk.domain import Desk
from mydesk.runtime import Runtime

NOW = datetime(2026,12,13,3,tzinfo=timezone.utc)
HOST = {'provider':'local', 'name':'本机', 'enabled':True}
PANEL = {'provider':'1panel', 'name':'远程', 'url':'https://panel.example.org', 'api_key':'fixture-only'}
SAMPLE = dict(status='up', cpu=11.5, ram=48.3, disk=78.4, uptime=300,
              load=[.1,.2,.3], network=dict(sent_bytes_per_second=135, received_bytes_per_second=45))


class LocalMonitorTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.desk = Desk(self.root/'desk.sqlite3')
        self.config = {'network':{'enabled':False}, 'server_sources':{'beijing':HOST}}

    def test_switch_removes_credentials_and_backup_merge_preserves_local_identity(self):
        settings = Settings(self.root/'settings.json')
        settings.update({'server_sources':{'beijing':PANEL}})
        settings.update(self.config)
        self.assertEqual(settings.value['server_sources']['beijing'],HOST)
        self.assertFalse(settings.public()['server_sources']['beijing']['credential_set'])
        settings.update({'server_sources':settings.public()['server_sources']})
        self.assertNotIn('fixture-only',settings.path.read_text())
        backup=Backups(settings,self.root)
        password='local-monitor-test'
        blob=backup.export(password)
        preview=backup.preview(blob,password,'merge','session')
        self.assertEqual(preview['counts']['server_sources']['updated'],1)
        backup.apply(preview['preview_id'],'session',True)
        self.assertEqual(settings.value['server_sources'],{'beijing':HOST})
        for bad in ({'another':HOST,'same':HOST},{'bad':{**HOST,'url':'https://example.org'}},
                    {'bad':{**HOST,'api_key':'forbidden'}},{'beijing':{**PANEL,'api_key':''}}):
            with self.assertRaises(ValueError):
                settings.update({'server_sources':bad})
        self.assertEqual(settings.value['server_sources'],{'beijing':HOST})

    async def test_authenticated_settings_and_connection_check_use_local_reader(self):
        async with TestClient(TestServer(create_app(self.root,scheduling=False))) as client:
            credentials=json.loads((self.root/'local-access.json').read_text())
            login=await (await client.post('/api/login',json=credentials)).json()
            headers={'X-MyDesk-CSRF':login['csrf']}
            public=await (await client.get('/api/settings')).json()
            self.assertIsInstance(public['capabilities']['local_monitor'],bool)
            saved=await client.put('/api/settings',json=self.config,headers=headers)
            self.assertEqual(saved.status,200)
            with patch('mydesk.runtime.poll_host_metrics',new=AsyncMock(return_value=SAMPLE)) as reader:
                response=await client.post('/api/command',headers=headers,
                    json={'action':'service/check','payload':{'kind':'servers','id':'beijing'}})
                self.assertTrue((await response.json())['connected'])
                reader.assert_awaited_once_with()

    async def test_mixed_sources_and_transient_failures_survive_restart(self):
        self.config['server_sources']['remote']=PANEL
        rt=Runtime(self.desk,self.config,None,None)
        failure=OSError('private path and credentials')
        results=[SAMPLE,failure,failure,failure,{**SAMPLE,'cpu':29}]
        with patch('mydesk.runtime.poll_host_metrics',new=AsyncMock(side_effect=results)), \
             patch('mydesk.runtime.OnePanel.poll',new=AsyncMock(return_value=SAMPLE)) as remote:
            for index in range(5):
                if index==2:
                    rt=Runtime(self.desk,self.config,None,None)
                now=NOW+timedelta(minutes=index)
                await rt.refresh(now)
                snapshot=await rt.snapshot(now)
                local,other=snapshot['feeds']['servers']['data']['items']
                self.assertEqual((local['id'],local['provider'],other['status']),('beijing','local','up'))
                self.assertEqual(local['cpu'],29 if index==4 else 11.5)
                self.assertEqual(local['updated_at'],(now if index==4 else NOW).isoformat())
                self.assertEqual(local.get('consecutive_failures',0),index if index<4 else 0)
                self.assertEqual(bool(local.get('retrying')),index in (1,2))
                self.assertEqual(bool(local.get('error')),index==3)
                self.assertEqual([e['id'] for e in snapshot['attention']],['beijing'] if index==3 else [])
                self.assertNotIn('private path',str(snapshot))
                if index==3:
                    self.assertEqual(snapshot['attention'][0]['destination']['type'],'server')
            self.assertEqual(remote.await_count,5)

    async def test_first_sample_failure_has_no_fake_metrics_or_early_alert(self):
        rt=Runtime(self.desk,self.config,None,None)
        with patch('mydesk.runtime.poll_host_metrics',new=AsyncMock(side_effect=OSError())):
            await rt.refresh(NOW)
        state=await rt.snapshot(NOW)
        row=state['feeds']['servers']['data']['items'][0]
        self.assertEqual(row['status'],'unknown')
        self.assertIsNone(row['updated_at'])
        self.assertIsNone(row['cpu'])
        self.assertFalse(state['attention'])
