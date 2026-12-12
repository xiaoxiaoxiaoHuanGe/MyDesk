import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

from aiohttp.test_utils import TestClient, TestServer

from mydesk.app import STATE, create_app
from mydesk.attention import actionable_attention


class WorkbenchUpgradeTests(unittest.IsolatedAsyncioTestCase):
    async def test_assistant_is_private_and_old_feed_is_retired(self):
        with tempfile.TemporaryDirectory() as directory:
            async with TestClient(TestServer(create_app(directory, scheduling=False))) as client:
                route = '/api/assistant/settings'
                self.assertEqual((await client.post(route, json={})).status, 401)
                credentials = json.loads((Path(directory)/'local-access.json').read_text())
                session = await (await client.post('/api/login', json=credentials)).json()
                self.assertEqual((await client.post(route, json={})).status, 403)
                headers = {'X-MyDesk-CSRF': session['csrf']}
                response = await client.post(route, json={}, headers=headers)
                self.assertEqual(response.status, 200)
                self.assertFalse((await response.json())['configured'])
                self.assertEqual((await client.get('/api/x-digest/feed')).status, 404)
                self.assertEqual((await client.post('/api/x-digest/ingest', json={}, headers=headers)).status, 404)

    async def test_older_android_sees_current_occurrence_without_unknown_monthly_rule(self):
        with tempfile.TemporaryDirectory() as directory:
            app = create_app(directory, scheduling=False)
            async with TestClient(TestServer(app)) as client:
                login = json.loads((Path(directory)/'local-access.json').read_text())
                session = await (await client.post('/api/login', json=login)).json()
                headers = {'X-MyDesk-CSRF':session['csrf'], 'X-MyDesk-Client':'android'}
                monthly = dict(id='r', repeat=dict(days=[], day_of_month=12))
                snapshot = dict(reminders=[monthly])
                with patch.object(app[STATE]['runtime'], 'command', AsyncMock(return_value=snapshot)):
                    async def fetch():
                        result = await client.post('/api/command', json={'action':'snapshot'}, headers=headers)
                        return (await result.json())['reminders'][0]
                    self.assertIsNone((await fetch()).get('repeat'))
                    headers['X-MyDesk-Monthly']='1'
                    self.assertEqual(await fetch(),monthly)

    def test_task_ack_only_applies_to_the_same_occurrence(self):
        task = dict(task_id='github.demo', event_id='run1', timestamp='2026-12-12T08:00:00Z')
        state = dict(tasks=[task], attention=[dict(kind='task', id='github.demo', title='签到', message='失败')])
        first = actionable_attention(state)[0]['ack_token']
        self.assertEqual(first, actionable_attention(state)[0]['ack_token'])
        task['event_id'] = 'run2'
        self.assertNotEqual(first, actionable_attention(state)[0]['ack_token'])
