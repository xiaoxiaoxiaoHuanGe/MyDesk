import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch
from uuid import uuid4

from mydesk.assistant import Assistant
from mydesk.domain import Desk
from mydesk.runtime import Runtime


class StepIntentTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        directory = Path(tmp.name)
        config = {'github': dict(owner='owner', repo='repo', workflow='steps.yml', ref='main')}
        self.rt = Runtime(Desk(directory / 'desk.db'), config, None, AsyncMock())
        self.rt.github = AsyncMock()
        self.rt.github.dispatch.return_value = {'run_id': 123, 'url': 'https://example.test/'}
        self.bot = Assistant(self.rt, directory)
        self.bot._route = AsyncMock(return_value={'action': 'steps_start'})
        config = patch('mydesk.assistant.configured', return_value={})
        config.start()
        self.addCleanup(config.stop)

    async def ask(self, text, session=None):
        return await self.bot.request('user', 'chat', dict(
            text=text, session_id=session, request_id=uuid4().hex))

    async def test_voice_homophone_needs_step_context(self):
        result = await self.ask('微信部署从 540 到 6810，耗时一小时。')
        self.assertTrue(result['changed'])
        self.assertEqual(result['reason'], 'step_homophone')
        self.rt.github.dispatch.assert_awaited_once_with(540)
        self.assertIn('6,810', result['reply'])
        self.assertIn('60 分钟', result['reply'])
        self.bot._route.assert_not_awaited()

    async def test_homophone_with_no_context_is_a_question(self):
        result = await self.ask('部署从6821到8912，用一个小时')
        self.assertFalse(result['changed'])
        self.assertIn('部署', result['reply'])
        self.assertIn('步数', result['reply'])
        self.rt.github.dispatch.assert_not_awaited()

    async def test_server_or_version_cannot_fill_missing_step_count(self):
        for text in ('容器部署从540到6810，耗时一小时', '网站部署版本号540', '订单号是540',
                     '微信部署服务从540到6810，耗时60分钟', '如果部署从540步到6810步，一小时'):
            with self.subTest(text=text):
                pending = await self.ask('微信步数到8912，用一个小时')
                result = await self.ask(text, pending['session_id'])
                self.assertFalse(result['changed'])
        self.rt.github.dispatch.assert_not_awaited()

    async def test_number_fills_only_the_missing_field_then_repeat_shows_progress(self):
        pending = await self.ask('步数到8912，用一个小时')
        self.assertIn('从多少步', pending['reply'])
        self.assertTrue((await self.ask('6821', pending['session_id']))['changed'])
        repeated = await self.ask('微信步数从6821到8912，一小时')
        self.assertFalse(repeated['changed'])
        self.assertNotIn('confirm_id', repeated)
        self.assertIn('8,912', repeated['reply'])
        self.rt.github.dispatch.assert_awaited_once_with(6821)

    async def test_fresh_range_does_not_reuse_stale_duration(self):
        pending = await self.ask('步数到8912，用一个小时')
        result = await self.ask('微信步数从540到6810', pending['session_id'])
        self.assertIn('多长时间', result['reply'])
        self.rt.github.dispatch.assert_not_awaited()
        completion = await self.ask('四十五分钟', result['session_id'])
        self.assertIn('45 分钟', completion['reply'])
        self.rt.github.dispatch.assert_awaited_once_with(540)

    async def test_conflicting_quantities_or_durations_never_dispatch(self):
        for text in ('微信步数从540到6810或6900，用一小时', '步数从540到6810，一小时还是两小时',
                     '微信步数从5 40到6810，30分钟', '微信步数从540到6810，60分钟或30分钟',
                     '昨天微信步数从540到6810，用一小时', '步数从540到6810，用三十分钟后再执行'):
            with self.subTest(text=text):
                result = await self.ask(text)
                self.assertFalse(result['changed'])
        self.rt.github.dispatch.assert_not_awaited()

    async def test_lower_target_asks_only_for_the_target(self):
        question = await self.ask('步数从6821到540，一小时')
        self.assertIn('6,821', question['reply'])
        self.assertIn('540', question['reply'])
        result = await self.ask('8912', question['session_id'])
        self.assertTrue(result['changed'])
        self.rt.github.dispatch.assert_awaited_once_with(6821)

    async def test_progress_question_after_plan_reads_actual_run(self):
        plan = await self.ask('步数从540到6810，一小时')
        progress = await self.ask('执行到哪了', plan['session_id'])
        self.assertIn('6,810', progress['reply'])
        self.assertFalse(progress['changed'])
        self.rt.github.dispatch.assert_awaited_once_with(540)
