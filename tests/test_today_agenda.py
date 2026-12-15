import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import AsyncMock, patch
from uuid import uuid4

from mydesk.assistant import Assistant
from mydesk.assistant_read import is_today_agenda, today_agenda
from mydesk.domain import Desk
from mydesk.runtime import Runtime


NOW = datetime(2026, 12, 15, 2, tzinfo=timezone.utc)  # 11:00 in Tokyo


class AgendaDetailsTests(unittest.TestCase):
    def test_other_spoken_forms(self):
        for text in ('我今天应该做些什么', '今天还有什么没做', '我今天还有哪些事没有完成',
                     '请帮我查一下今天的待办清单', '今天的行程', '今天还有啥没做的事'):
            with self.subTest(text=text):
                self.assertTrue(is_today_agenda(text))

    def test_snoozed_previous_occurrence_and_upcoming_repeat_both_due_today(self):
        previous = dict(title='旧提醒', status='pending', remind_at='2026-12-14T08:00Z')
        daily = dict(title='读书', status='snoozed', remind_at='2026-12-15T01:00Z',
                     scheduled_at='2026-12-14T19:00Z',
                     repeat=dict(days=list(range(1, 8)), hour=19, minute=0, timezone='UTC'))
        reply = today_agenda([previous] * 61 + [daily], NOW)
        self.assertNotIn('旧提醒', reply)
        self.assertRegex(reply, '01:00.*读书.*延后')
        self.assertRegex(reply, '19:00.*读书')
        self.assertEqual(1, reply.count('延后'))


class TodayAgendaTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.desk = Desk(Path(temp.name) / 'desk.db')
        self.rt = Runtime(self.desk, {'timezone': 'Asia/Tokyo'}, None, AsyncMock())
        self.bot = Assistant(self.rt, temp.name)
        self.enterContext(patch('mydesk.assistant.now_utc', return_value=NOW))
        self.enterContext(patch('mydesk.runtime.now_utc', return_value=NOW))
        self.enterContext(patch('mydesk.assistant.configured', return_value={}))
        # Reproduce a model that confuses personal plans with automatic check-ins.
        self.model = self.enterContext(patch('mydesk.assistant.complete',
            return_value='{"action":"read","source":"tasks"}'))
        self.rt.command = AsyncMock()

    async def ask(self, text, session_id=None):
        return await self.bot.request('a', 'chat',
            dict(text=text, request_id=uuid4().hex, session_id=session_id))

    async def test_today_lists_only_active_local_reminders_in_time_order(self):
        created = NOW - timedelta(days=2)
        self.desk.create_reminder('晚间电话', '2026-12-15T14:59Z', created)
        self.desk.create_reminder('午夜交表', '2026-12-14T15:00Z', created)
        self.desk.create_reminder('明天', '2026-12-15T15:00Z', created)
        self.desk.create_reminder('昨天', '2026-12-14T14:59Z', created)
        row = self.desk.create_reminder('取件', NOW - timedelta(hours=1), created)
        self.desk.reminder_action(row['id'], 'snooze', NOW, minutes=30)
        daily = dict(days=list(range(1, 8)), hour=9, minute=15, timezone='Asia/Tokyo')
        row = self.desk.create_reminder('暂停项', None, created, repeat=daily)
        self.desk.reminder_action(row['id'], 'pause', NOW)
        self.desk.create_reminder('晨会', None, created, repeat=daily)
        # The previous pending occurrence is still stored until the next one fires.
        self.desk.create_reminder('跑步', None, created, repeat=dict(daily, hour=18))
        for action in ('complete', 'cancel'):
            row = self.desk.create_reminder(action, NOW, created)
            self.desk.reminder_action(row['id'], action, NOW)

        answer = await self.ask('我今天要做什么事情')
        self.assertFalse(answer['changed'])
        lines = answer['reply'].splitlines()
        expected = [('00:00', '午夜交表'), ('09:15', '晨会'), ('11:30', '取件'),
                    ('18:15', '跑步'), ('23:59', '晚间电话')]
        for time, title in expected:
            self.assertTrue(any(time in line and title in line for line in lines), lines)
        self.assertEqual([title for line in lines for _, title in expected if title in line],
                         [title for _, title in expected])
        for title in ('昨天', '明天', '暂停项', 'complete', 'cancel'):
            self.assertNotIn(title, answer['reply'])
        self.assertIn('已到', answer['reply'])
        self.model.assert_not_awaited()
        self.rt.command.assert_not_awaited()

    async def test_common_spoken_queries_are_read_only_even_after_a_task_query(self):
        self.desk.create_reminder('交房租', NOW + timedelta(hours=1), NOW)
        self.model.side_effect = ['{"action":"read","source":"tasks"}', 'GitHub 签到已完成']
        first = await self.ask('今天的 GitHub 签到任务怎么样了？')
        self.assertIn('签到', first['reply'])
        self.assertEqual(json.loads(self.model.await_args.args[2])['source'], 'tasks')
        self.model.reset_mock()
        self.model.side_effect = None
        for text in ('我今天要做什么', '今天有什么提醒？', '今天我需要做哪些事情',
                     '我今天还有什么事要做吗', '今天要干嘛', '今天有哪些待办事项',
                     '今天的安排有哪些？', '帮我看看，今天有什么要做的事？', '今日待办'):
            with self.subTest(text=text):
                result = await self.ask(text, first['session_id'])
                self.assertIn('交房租', result['reply'])
                self.assertFalse(result['changed'])
        self.model.assert_not_awaited()
        self.rt.command.assert_not_awaited()

    async def test_empty_day_does_not_substitute_workflow_status(self):
        result = await self.ask('今天有什么事要做？')
        self.assertIn('今天', result['reply'])
        self.assertIn('没有', result['reply'])
        self.assertIn('提醒', result['reply'])
        self.model.assert_not_awaited()

    async def test_commands_and_other_sources_still_reach_router(self):
        self.model.return_value = '{"action":"ask","reply":"请补充条件"}'
        for text in ('今天有什么自动任务', '今天有哪些签到任务', '今天有什么邮件',
                     '今天提醒我下班后买菜', '取消今天的提醒', '今天有哪些提醒已完成',
                     '今天有什么提醒，顺便帮我查一下步数', '明天要做什么'):
            with self.subTest(text=text):
                self.assertEqual((await self.ask(text))['reply'], '请补充条件')
