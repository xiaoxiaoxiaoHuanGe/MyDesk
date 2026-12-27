"""Regression suite for the 5.1 workbench. Synthetic rows and a local IMAP fixture only."""
import asyncio
from datetime import datetime, timezone, timedelta
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch,MagicMock
from mydesk.domain import Desk
from mydesk.inbox import Inbox
from mydesk.runtime import Runtime
from mydesk.app import create_app

NOW=datetime.now(timezone.utc)

class ArchivePaging(unittest.TestCase):
    def setUp(self):
        d=tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.desk=Desk(Path(d.name)/'desk.sqlite')
        self.box=Inbox(self.desk)
        self.sources=[self.box.create({'kind':'text','name':n}) for n in ['a','b']]
    def send(self,s,n,when):
        v=self.sources[s]
        self.box.receive(v['id'],v['receive_path'].split('/')[-1],
                         dict(msg_type='text',content={'text':str(n)}),None,when)

    def test_expire_then_restore_keeps_text_and_does_not_rearchive_on_next_poll(self):
        self.send(0,1,NOW-timedelta(hours=72))
        self.send(1,2,NOW-timedelta(hours=72)+timedelta(seconds=3))
        view=self.box.snapshot(NOW)
        self.assertEqual(view['unread'],1)
        self.assertEqual((view['inbox_count'],view['archive_count']),(1,1))
        a=self.box.page(archived=True,now=NOW)['items'][0]
        self.assertEqual(self.box.detail(a['id'])['body'],'1')
        self.box.archive({'ids':[a['id']],'archived':False},NOW)
        self.assertEqual(self.box.snapshot(NOW+timedelta(minutes=5))['recent'][0]['id'],a['id'])
        self.assertEqual(self.box.snapshot(NOW+timedelta(hours=72))['archive_count'],2)

    def test_count_pages_filter_and_anchor_without_duplicates(self):
        for i in range(44):self.send(i%2,i,NOW)
        first=self.box.page(20,now=NOW,page=1)
        self.assertEqual((first['total'],first['pages'],first['archive_count']),(44,3,0))
        self.send(1,44,NOW)
        pages=[self.box.page(20,page=n,anchor=first['anchor'],now=NOW) for n in [1,2,3]]
        self.assertEqual([x['body'] for p in pages for x in p['items']],list(map(str,range(43,-1,-1))))
        self.assertTrue(all('idempotency_key' not in x for p in pages for x in p['items']))
        self.box.archive(dict(ids=[first['items'][0]['id']],archived=True),NOW)
        q=self.box.page(20,source_id=self.sources[1]['id'],now=NOW,page=2)
        self.assertEqual((q['total'],q['archive_count'],q['page'],len(q['items'])),(22,1,2,2))
        self.assertEqual(self.box.page(20,page=99,now=NOW,archived=True)['page'],1)
        for bad in [dict(page=-1),dict(page=0),dict(anchor=-10),dict(before=3,page=1)]:
            with self.assertRaises(ValueError):self.box.page(now=NOW,**bad)

    def test_scanned_login_routes_gone(self):
        self.assertFalse(any('/qr-login' in route.resource.canonical for route in create_app(Path(self.desk.path).parent,scheduling=False).router.routes()))

class MailPrefetch(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        d=tempfile.TemporaryDirectory();self.addCleanup(d.cleanup)
        self.desk=Desk(Path(d.name)/'d.db')
        self.spec=dict(name="Inbox",username="someone@example.invalid",password="demo")
        self.rt=Runtime(self.desk,dict(gmail_accounts={'a':self.spec}),None,None)
        self.valid=b'19'
        self.client=MagicMock()
        self.client.select.return_value=('OK',[])
        self.client.response.side_effect=lambda k:('UIDVALIDITY',[self.valid])
        self.bodies=[]
        def cmd(op,uid,opts):
            if op=='search':return 'OK',[b'11 12']
            if 'HEADER.FIELDS' in opts:
                return 'OK',[(b'1 (RFC822.SIZE 55 FLAGS ()',b'From: Test <test@example.invalid>\r\nSubject: Fixture\r\n\r\n')]
            self.assertIn('BODY.PEEK',opts)
            self.bodies.append(str(uid))
            if self.fail:raise OSError('failed to read body')
            return 'OK',[(b'1 (RFC822.SIZE 18',b'Subject: x\r\n\r\nlocal-preview-text')]
        self.fail=False
        self.client.uid.side_effect=cmd
        m=patch("mydesk.providers.mail_connection")
        self.conn=m.start();self.addCleanup(m.stop)
        self.conn.return_value.__enter__.return_value=self.client
    async def sync(self):
        v=await self.rt.poll_mail_accounts(NOW)
        self.assertNotIn('local-preview-text',str(v))
        self.assertEqual(len(v['items']),2)
        self.desk.set_feed('mail',v,NOW)
        return v

    async def test_headers_prefetch_only_once_per_uidvalidity(self):
        await self.sync()
        self.assertEqual(self.conn.call_count,1)
        self.assertEqual(len(self.bodies),2)
        for _ in range(2):self.assertEqual((await self.rt.mail_detail('a','12'))['body'],'local-preview-text')
        self.assertEqual(self.conn.call_count,1)
        await self.sync()
        self.assertEqual(len(self.bodies),2)
        self.valid=b'20';await self.sync()
        self.assertEqual(len(self.bodies),4)
        self.assertNotIn(b'local-preview-text',Path(self.desk.path).read_bytes())
        self.spec['enabled']=False
        with self.assertRaises(LookupError):await self.rt.mail_detail('a','12')

    async def test_failure_nonblocking_and_demand_misses_coalesce(self):
        self.fail=True;await self.sync();self.fail=False
        n=self.conn.call_count
        await asyncio.gather(*(self.rt.mail_detail('a','11') for _ in range(3)))
        self.assertEqual(self.conn.call_count,n+1)
        self.spec['username']='another@example.invalid'
        with self.assertRaises(LookupError):await self.rt.mail_detail('a','11')

    async def test_prefetch_expiration_and_restart(self):
        await self.sync()
        self.rt=Runtime(self.desk,self.rt.config,None,None)
        await self.sync()
        self.assertEqual(len(self.bodies),2)
        await self.rt.poll_mail_accounts(NOW+timedelta(days=8))
        self.assertEqual(len(self.bodies),4)
