import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import AsyncMock
from uuid import uuid4

from mydesk.domain import Desk, instant
from mydesk.mobile import Mobile, MobileConflict
from mydesk.runtime import Runtime
from mydesk.assistant_reminders import reminder_command

NOW=datetime(2026,12,25,9,tzinfo=timezone.utc)
DAILY=dict(days=list(range(1,8)),hour=12,minute=30,timezone='UTC')


class Editing(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        folder=tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.desk=Desk(Path(folder.name)/'desk.db')
        self.mobile=Mobile(self.desk)
        self.device=uuid4().hex
        self.mobile.register(dict(id=self.device,name='test'),'test')
        self.rt=Runtime(self.desk,{'timezone':'UTC'},None,AsyncMock())

    def test_offline_edit_idempotent_and_stale_action(self):
        before=NOW+timedelta(minutes=10)
        after=NOW+timedelta(hours=2)
        r=self.desk.create_reminder('one',before,NOW,nag_minutes=5)
        initial=self.desk.snapshot(NOW)['reminder_version']
        msg=dict(action='edit',device_id=self.device,operation_id=uuid4().hex,id=r['id'],revision=r['revision'],
                 occurred_at=NOW.isoformat(),patch=dict(time=after.isoformat(),title='two',nag_minutes=15))
        saved=self.mobile.reminder_action(msg,NOW)
        self.assertEqual(self.mobile.reminder_action(msg,NOW),saved)
        self.assertGreater(saved['reminder_version'],initial)
        self.assertEqual(saved['nag_minutes'],15)
        self.assertEqual(saved['title'],'two')
        self.assertFalse(self.desk.reminder_is_current(r['id'],r['revision'],before))
        self.assertFalse(self.desk.due_reminders(before))
        self.assertTrue(self.desk.reminder_is_current(r['id'],saved['revision'],after))
        with self.assertRaises(MobileConflict):
            self.mobile.reminder_action(dict(msg,patch={'title':'different'}),NOW)
        with self.assertRaises(MobileConflict):
            self.mobile.reminder_action(dict(msg,action='complete',operation_id=uuid4().hex),NOW)

    def test_only_this_occurrence_earlier_or_later(self):
        for hours in [1,5,30]:
            r=self.desk.create_reminder('daily',NOW,NOW,repeat=DAILY)
            at=NOW+timedelta(hours=hours)
            saved=self.desk.edit_reminder(r['id'],r['revision'],dict(time=at.isoformat()),NOW)
            self.assertEqual(saved['repeat'],r['repeat'])
            found=next(x for x in self.desk.snapshot(at)['reminders'] if x['id']==r['id'])
            self.assertEqual(instant(found['remind_at']),at)
            following=self.desk.reminder_action(r['id'],'complete',at,revision=saved['revision'])
            self.assertEqual(instant(following['remind_at']),instant(r['remind_at'])+timedelta(days=2 if hours==30 else 1))

    def test_change_series_and_convert_to_once(self):
        r=self.desk.create_reminder('daily',NOW,NOW,repeat=DAILY,nag_minutes=5)
        new=NOW.replace(hour=16,minute=12)
        changed=self.desk.edit_reminder(r['id'],r['revision'],dict(time=new.isoformat(),repeat=dict(DAILY,hour=16,minute=12)),NOW)
        self.assertNotEqual(changed['repeat']['seed'],r['repeat']['seed'])
        self.assertEqual(instant(changed['remind_at']),new)
        next_row=self.desk.reminder_action(r['id'],'complete',new,revision=changed['revision'])
        self.assertEqual(instant(next_row['remind_at']),new+timedelta(days=1))
        once=self.desk.edit_reminder(r['id'],next_row['revision'],dict(repeat=None,nag_minutes=0),new)
        self.assertIsNone(once['repeat'])
        self.assertEqual(once['nag_minutes'],0)

    async def test_agent_reschedules_without_replacing_identity(self):
        r=self.desk.create_reminder('daily',NOW,NOW,repeat=DAILY)
        ctx={'reminder_id':r['id']}
        for scope,when in [('once','2026-12-25T13:00'),('series','15:30')]:
            turn=dict(context=ctx,text='刚才那个提醒改到新时间')
            from unittest.mock import Mock
            res=await reminder_command(self.rt,Mock(),turn,dict(action='reminder_update',title='',time=when,scope=scope),NOW)
            self.assertTrue(res['changed'])
            row=self.desk.snapshot(NOW)['reminders'][0]
            self.assertEqual(row['id'],r['id'])
            self.assertEqual(row['repeat']['hour'],12 if scope=='once' else 15)
            self.assertEqual(instant(row['remind_at']).hour,13 if scope=='once' else 15)

    def test_invalid_change_is_atomic(self):
        r=self.desk.create_reminder('test',NOW+timedelta(hours=1),NOW)
        for invalid in ({'time':NOW.isoformat()},{'nag_minutes':1441},{'repeat':{}},{'title':' '}):
            with self.assertRaises(ValueError):
                self.desk.edit_reminder(r['id'],r['revision'],invalid,NOW)
        self.assertEqual(self.desk.snapshot(NOW)['reminders'][0]['revision'],r['revision'])
