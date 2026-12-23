import asyncio
import json
import os
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import AsyncMock, patch
from urllib.parse import parse_qs, urlsplit

from mydesk.domain import Desk
from mydesk.github_checkins import CheckinGitHub, task_binding
from mydesk.runtime import Runtime
from mydesk.task_result import parse_result


class RecoveryTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.desk = Desk(Path(folder.name) / 'desk.db')
        self.spec = dict(owner='example', repo='forum', workflow='sign.yml', ref='main', adapter='standard',
                         name='论坛签到', step='MyDesk result', token='read-secret')
        self.task_id = 'github.sign.' + task_binding(self.spec)
        self.config = {'github_tasks': {'sign': self.spec}, 'timezone': 'UTC', 'network': {'enabled': False}}
        self.now = datetime.now(timezone.utc)
        self.run = dict(id=42, run_attempt=1, head_branch='main', status='completed', conclusion='failure',
                        path='.github/workflows/sign.yml', updated_at=self.now.isoformat(), event='schedule')
        self.job = dict(id=28, conclusion='failure', steps=[dict(name='MyDesk result', conclusion='success')])
        self.business = dict(kind='checkin', date=self.now.date().isoformat(), account='primary',
                             status='failed', reason='network', isolated=True, idempotent=True, retries=0)
        self.result = dict(version=1, status='failed', message='临时故障', business=self.business)
        self.request = self.enterContext(patch.object(CheckinGitHub, 'request', side_effect=self.respond))
        self.log = self.enterContext(patch.object(CheckinGitHub, 'job_log', side_effect=self.job_log))
        self.enterContext(patch.dict(os.environ, {'MYAGENT_GITHUB_RETRY_TOKENS': '{}'}))

    async def job_log(self, job_id):
        return 'Cookie=private\nMYDESK_RESULT=' + json.dumps(self.result)

    async def respond(self, method, path, *args):
        self.assertEqual(method, 'GET')
        if '/jobs?' in path:
            return {'total_count': 1, 'jobs': [self.job]}
        if '/workflows/' in path:
            return {'total_count': 1, 'workflow_runs': [self.run]}
        return self.run

    async def inspect(self):
        self.rt = Runtime(self.desk, self.config, None, None)
        await self.rt.refresh(self.now, force=True)
        from mydesk.recovery import inspect_tasks
        items = await inspect_tasks(self.rt)
        self.assertEqual(len(items), 1)
        self.assertNotIn('secret', str(items))
        self.assertNotIn('private', str(items))
        return items[0]

    def authorize(self):
        os.environ['MYAGENT_GITHUB_RETRY_TOKENS'] = json.dumps({self.task_id:'write-secret'})

    def test_extended_receipt_validates_tags_dates_and_boolean_types(self):
        def parse():
            return parse_result(['MYDESK_RESULT=' + json.dumps(self.result)])
        self.assertEqual(parse()['business'], self.business)
        for key, value in [('date','2026-02-29'),('account','person@example.org'),('isolated','yes'),
                           ('retries',True), ('status','replay'),('reason','please retry')]:
            with self.subTest(key=key), patch.dict(self.business, {key:value}), self.assertRaises(ValueError):
                parse()

    async def test_business_success_overrides_failed_notification_and_step(self):
        self.business.update(status='success', reason='notification')
        self.result.update(status='success', message='已签到')
        self.job['steps'][0]['conclusion']='failure'
        self.authorize()
        item = await self.inspect()
        event = self.desk.task_history()[0]
        self.assertEqual(event['status'], 'success')
        self.assertIn('通知', event['message'])
        self.assertEqual(item['status'], 'success')
        self.assertFalse(item['retryable'])

    async def test_default_read_only_authorization_recheck_and_persistent_dedup(self):
        item = await self.inspect()
        self.assertFalse(item['available'])
        self.assertFalse(item['retryable'])
        self.assertEqual(item['id'], self.task_id)
        self.assertEqual(item['reason'], 'network')
        self.authorize()
        self.assertTrue((await self.inspect())['retryable'])
        from mydesk.recovery import retry_task
        def attempt():
            return retry_task(self.rt, self.task_id, '42', 1)
        with patch.object(CheckinGitHub, 'rerun_failed', AsyncMock()) as send:
            answers = await asyncio.gather(attempt(), attempt())
            self.assertEqual([x['status'] for x in answers].count('queued'), 1)
            self.assertFalse((await self.inspect())['retryable'])
            self.assertNotEqual((await attempt())['status'], 'queued')
            send.assert_awaited_once()

    async def test_revocation_and_changed_run_block_dispatch(self):
        self.authorize()
        await self.inspect()
        from mydesk.recovery import retry_task
        with patch.object(CheckinGitHub, 'rerun_failed', AsyncMock()) as send:
            os.environ['MYAGENT_GITHUB_RETRY_TOKENS'] = '{}'
            self.assertEqual((await retry_task(self.rt, self.task_id, '42', 1))['status'], 'failed')
            self.authorize()
            self.run['run_attempt'] = 2
            self.assertNotEqual((await retry_task(self.rt, self.task_id, '42', 1))['status'], 'queued')
            send.assert_not_awaited()

    async def test_timeout_prevents_retry_even_after_restart(self):
        self.authorize()
        await self.inspect()
        from mydesk.recovery import retry_task
        with patch.object(CheckinGitHub, 'rerun_failed', AsyncMock(side_effect=TimeoutError)) as send:
            reply = await retry_task(self.rt, self.task_id, '42', 1)
            self.assertEqual(reply['status'], 'unknown')
            self.assertFalse((await self.inspect())['retryable'])
            await retry_task(self.rt, self.task_id, '42', 1)
            send.assert_awaited_once()

    async def test_same_day_verified_success_blocks_another_run(self):
        self.authorize()
        with patch.dict(self.business, status='already_done'):
            self.assertEqual((await self.inspect())['status'], 'success')
        self.run['id'] += 1
        item = await self.inspect()
        self.assertFalse(item['retryable'])
        self.assertIn('已签到',item['detail'])

    async def test_empty_log_is_rechecked(self):
        self.authorize()
        self.log.side_effect = None
        self.log.return_value = ''
        self.assertEqual((await self.inspect())['status'],'unknown')
        self.log.side_effect = self.job_log
        self.assertTrue((await self.inspect())['retryable'])

    async def test_deny_from_write_api_requires_new_authorization(self):
        self.authorize()
        await self.inspect()
        from mydesk.recovery import retry_task
        with patch.object(CheckinGitHub, 'rerun_failed', AsyncMock(side_effect=PermissionError)):
            self.assertEqual((await retry_task(self.rt, self.task_id,'42',1))['status'],'failed')
            result = await self.inspect()
            self.assertEqual(result['status'],'auth')
            self.assertFalse(result['retryable'])

    async def test_identity_and_internal_retry_block_over_budget(self):
        self.authorize()
        self.business.update(retries=1)
        self.run.update(run_attempt=2)
        self.assertFalse((await self.inspect())['retryable'])
        self.spec.update(owner='new-owner')
        result = await self.inspect()
        self.assertNotEqual(result['id'],self.task_id)
        self.assertFalse(result['available'])

    async def test_auth_partial_unknown_and_uncertain_workflows_never_retry(self):
        self.authorize()
        for changes, state in [
                ({'reason':'auth'}, 'auth'), ({'status':'unknown'}, 'unknown'),
                ({'status':'partial'}, 'warning'), ({'isolated':False}, 'failed'),
                ({'idempotent':False}, 'failed'), ({'retries':2}, 'failed'),
                ({'reason':'script'}, 'failed')]:
            with self.subTest(changes=changes), patch.dict(self.business, changes):
                self.run['id'] += 1
                item = await self.inspect()
                self.assertEqual(item['status'], state)
                self.assertFalse(item['retryable'])
        self.run['id'] += 1
        self.result.pop('business')
        self.result['message'] = '网络超时。请自动重试'
        self.assertFalse((await self.inspect())['retryable'])

    async def test_pagination_recovers_older_runs(self):
        self.spec['adapter'] = 'workflow'
        pages = []
        async def paged(method, path):
            query = parse_qs(urlsplit(path).query)
            n = int(query['per_page'][0])
            page = int(query.get('page', ['1'])[0])
            pages.append(page)
            return dict(total_count=n+1, workflow_runs=[
                dict(self.run,id=i) for i in (range(n+1,1,-1) if page==1 else [1])])
        self.request.side_effect = paged
        await Runtime(self.desk,self.config,None,None).refresh(self.now)
        self.assertEqual(pages, [1,2])
        self.assertTrue(any('.1.1.completed' in row['event_id'] for row in self.desk.task_history(200)))
