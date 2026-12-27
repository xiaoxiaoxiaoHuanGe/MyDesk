"""Regression boundaries for 5.1. No production data or model traffic."""
import asyncio
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import AsyncMock, MagicMock, patch
from datetime import datetime,timezone,timedelta
from uuid import uuid4
from mydesk import assistant_controls as ctrl, conversation_memory as cm, model_providers as providers
from mydesk.dsh_engine import Engine
from mydesk.domain import Desk
from mydesk.steward import Watch
from mydesk.steward_chat import Operator
from mydesk.runtime import Runtime
from mydesk.app import create_app, STATE
from aiohttp.test_utils import TestClient,TestServer


class Controls(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        root=tempfile.TemporaryDirectory();self.addCleanup(root.cleanup)
        self.path=Path(root.name)
        self.w=Watch(self.path,{})
        self.addCleanup(self.w.db.close)
        runtime=AsyncMock()
        runtime.config={'timezone':'Asia/Shanghai'}
        self.a=Operator(runtime,self.path,self.w)
        self.a.store.save('local',dict(model='gpt-6.2-sol',proxy='',api_key='first-testing-key',base_url='https://api.openai.com/v1'))
        self.e=Engine(self.a,'local',self.path)
        self.addAsyncCleanup(self.e.close)

    def test_safe_preference_management(self):
        for t in ('如果把每日模型调用上限改为 500 次会怎么样？','不要把每日模型调用改为 9','帮我查下邮件里的模型额度','今天增加5次提醒','明天的签到任务',
                  '如果把免打扰改成 21:00 到 07:00 呢？','我希望看一下静默时段怎么改'):
            result=ctrl.direct(self.w,t) or {}
            self.assertFalse(result.get('changed'),t)
        for t in ('每日调用上限改为 500 次','把每天的模型请求上限设置为五百次','把每日限额改为500次','今日模型调用上限设置为五百次'):
            self.assertTrue((ctrl.direct(self.w,t) or {}).get('changed'),t)
            self.assertEqual(self.w.daily_limit(),500)
        self.assertIn('500',ctrl.direct(self.w,'今天还能调用多少次？')['reply'])
        self.assertTrue(ctrl.direct(self.w,'把免打扰时间设置为晚上十一点半到早上八点')['changed'])
        self.assertEqual(self.w.cfg['quiet_start'],'23:30')
        self.assertEqual(self.w.cfg['quiet_end'],'08:00')

    def test_credentials_never_appear_in_setup_or_memory(self):
        userinfo = f'user:{uuid4().hex}'
        for t in ('api_key = test-key-12345678','我的验证码是 3518','sk-'+'x'*66,'密钥是 secretvalue',
                  'https://example.org/v1?api_key=secretxyz',f'帮我接入厂商 https://{userinfo}@example.org'):
            self.assertFalse(cm.eligible(t),t)
            self.assertTrue(cm.sensitive(t),t)
        self.assertFalse(cm.sensitive('查看 MyDesk-Settings-Organizer.html'))
        self.assertFalse(cm.sensitive('密钥是什么？'))
        with self.assertRaises(ValueError):
            self.e.admit(dict(text='API_KEY=test-12345678',provider='openai',request_id=uuid4().hex))

    async def test_onboarding_never_implies_consent_or_reuses_another_account(self):
        data=dict(op='add_provider',name='示例',confirmed_host='api.example.org',
                  base_url='https://api.example.org/v1/chat/completions',api_key=uuid4().hex)
        models=['test-chat','test-with-tools']
        async def mock(c,path,**kw):
            self.assertEqual(c['base_url'],'https://api.example.org/v1')
            if path=='models':return {'data':[{'id':m} for m in models]}
            if 'tools' in kw['body']:raise ValueError('no tool support')
            return {'choices':[{'message':{'content':'OK'}}]}
        with patch.object(providers,'api',mock):
            out=await self.e.settings(data)
            ident=out['options'][-1]['id']
            self.assertFalse(out['conversation_models'][ident][0]['tools'])
            self.assertEqual(self.e.selected(),'openai')
            with self.assertRaises(ValueError):
                await self.e.settings({**data,'replace_id':ident,'base_url':'https://other.example.org/v1','confirmed_host':'other.example.org'})
            self.assertEqual(self.e.config('openai')['api_key'],'first-testing-key')
            sid=uuid4().hex
            with self.e.store.connect() as db:
                db.execute("INSERT INTO conversations VALUES (?,?,?,?,?)",('local',sid,'demo','2026-01-01','{}'))
            with self.assertRaises(ValueError):
                self.e.admit(dict(text='测试',provider=ident,session_id=sid,request_id=uuid4().hex,
                                  conversation_model='test-chat',conversation_effort='none'))

    async def test_voice_controls_read_back_actual_configuration(self):
        rid=uuid4().hex
        with patch('mydesk.agent_voice.save',return_value=dict(voice_id=rid,voice_seconds=2)), \
             patch('mydesk.agent_voice.read',return_value='fixture'), \
             patch('mydesk.agent_voice.interpret',return_value=('把静默时段改成 22:45 到次日 07:15','')):
            self.e.admit(dict(audio='fixture',request_id=rid,provider='openai'))
            await self.e.active[rid].task
        self.assertEqual(self.w.cfg['quiet_end'],'07:15')
        self.assertIn('22:45',self.e.status(rid)['reply'])

    async def test_memory_for_new_turn_only_and_no_duplicates(self):
        q='我偏好用中文整理报告。'
        cm.integrate(self.w,'openai',[dict(kind='偏好',topic='报告语言',body=q),
            dict(kind='偏好',topic='测试',body='请记住密钥是 TESTED_TOKEN_555')])
        prompts=[]
        async def fake(path,task,*args,**kw):
            prompts.append(json.loads(task['prompt']))
            return '已记录'
        with patch('mydesk.dsh_engine.run_harness',fake):
            rid=uuid4().hex
            self.e.admit(dict(text='怎么整理报告',provider='openai',request_id=rid))
            await self.e.active[rid].task
        self.assertEqual(prompts[0]['memory'],[q])
        ident=self.w.manage({})['memories'][0]['id']
        self.w.manage({'op':'forget','id':ident})
        cm.integrate(self.w,'openai',[dict(kind='偏好',topic='报告语言',body=q)])
        self.assertEqual(cm.recall(self.w,'openai','报告'),[])

    def test_workbuddy_quiet_even_if_global_policy_is_all(self):
        from mydesk.agent_four import permit
        self.w.put('notify_level','all')
        self.assertFalse(permit(self.w,'github.sample','待核实'))
        self.assertTrue(permit(self.w,'github.sample','等待授权'))


class MessageWindow(unittest.IsolatedAsyncioTestCase):
    async def test_read_one_page_does_not_read_other_messages(self):
        with tempfile.TemporaryDirectory() as folder:
            app=create_app(folder,scheduling=False)
            async with TestClient(TestServer(app)) as client:
                data=json.loads((Path(folder)/'local-access.json').read_text())
                login=await (await client.post('/api/login',json=data)).json()
                hdr={'X-MyDesk-CSRF':login['csrf']}
                mailbox=app[STATE]['runtime'].inbox
                src=mailbox.create(dict(name='sample',kind='text'))
                now=datetime.now(timezone.utc)
                for i in range(42):
                    mailbox.receive(src['id'],src['receive_path'].split('/')[-1],
                        dict(msg_type='text',content={'text':str(i)}),None,now)
                batch=await (await client.get('/api/inbox?limit=20&page=2')).json()
                self.assertEqual([batch[k] for k in ['inbox_count','archive_count','pages','page']],[42,0,3,2])
                ids=[x['id'] for x in batch['items']]
                self.assertEqual(len(ids),20)
                self.assertEqual((await client.post('/api/inbox/read',json={'ids':ids},headers=hdr)).status,200)
                self.assertEqual(mailbox.snapshot(now)['unread'],22)
                self.assertEqual((await client.get('/api/inbox?page=0')).status,400)

    async def test_large_messages_are_not_prefetched(self):
        with tempfile.TemporaryDirectory() as folder:
            d=Desk(Path(folder)/'db')
            rt=Runtime(d,{'gmail_accounts':{'a':dict(name='A',username='a@example.invalid',password='example')}},None,None)
            session=MagicMock()
            session.select.return_value=('OK',[])
            session.response.return_value=('UIDVALIDITY',[b'123'])
            session.uid.side_effect=[('OK',[b'99']),('OK',[b'99']),('OK',[(b'1 (RFC822.SIZE 900000',b'Subject: a\r\n\r\n')])]
            with patch('mydesk.providers.mail_connection') as conn:
                conn.return_value.__enter__.return_value=session
                batch=await rt.poll_mail_accounts(datetime.now(timezone.utc))
            self.assertEqual(len(batch['items']),1)
            self.assertEqual(session.uid.call_count,3)
