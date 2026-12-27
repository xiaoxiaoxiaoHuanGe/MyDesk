"""5.1 model panel, conversation settings, memory and isolated endpoint tests."""
import asyncio
import json
import tempfile
import unittest
from datetime import timedelta
from pathlib import Path
from unittest.mock import patch, AsyncMock
from uuid import uuid4

from mydesk.steward import Watch
from mydesk.steward_chat import Operator
from mydesk.dsh_engine import Engine
from mydesk.dsh_tools import TaskTools
from mydesk.billing import SOL


class NewAgent(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        d=tempfile.TemporaryDirectory(); self.addCleanup(d.cleanup)
        self.root=Path(d.name)
        self.now=1798106400
        self.w=Watch(self.root,{},clock=lambda:self.now)
        self.addCleanup(self.w.db.close)
        self.rt=AsyncMock()
        self.rt.config={'timezone':'Asia/Shanghai'}
        self.rt.snapshot.return_value={'reminders':[],'tasks':[],'inbox':{},'feeds':{},'attention':[]}
        self.agent=Operator(self.rt,self.root,self.w)
        self.store=self.agent.store
        self.store.save('local',dict(model=SOL,proxy='',api_key='first-fixture',base_url='https://api.openai.com/v1'))
        self.e=Engine(self.agent,'local',self.root)
        self.addAsyncCleanup(self.e.close)

    async def send(self,text,**extra):
        data={'text':text,'request_id':uuid4().hex,'provider':'openai',**extra}
        self.e.admit(data)
        await asyncio.wait_for(self.e.active[data['request_id']].task,3)
        return self.e.status(data['request_id'])

    async def test_quota_management_after_model_limit_has_no_additional_charge(self):
        self.w.manage(dict(op='settings',budget=1))
        self.w.consume()
        with patch('mydesk.dsh_engine.run_harness',side_effect=AssertionError("no model at limit")):
            q=await self.send('今天还剩多少次调用额度？')
            self.assertIn('剩余 0',q['reply'])
            saved=await self.send('今天临时增加 100 次调用额度')
            self.assertTrue(saved['changed'])
            self.assertIn('101',saved['reply'])
            self.assertEqual(self.w.daily_limit(),101)
            self.assertEqual(self.w.usage(),1)
            self.now+=86400
            self.assertEqual(self.w.daily_limit(),1)
            self.assertTrue((await self.send('把每日模型调用上限提高到 500 次。'))['changed'])
            self.assertEqual(self.w.daily_limit(),500)
            self.assertIn('500',(await self.send('查询每日调用上限'))['reply'])

    async def test_quiet_and_policy_save_validate_read_back_without_approval(self):
        with patch('mydesk.dsh_engine.run_harness',side_effect=AssertionError("local request")):
            for q,start,end in [('把静默时间改为晚上十一点到早上七点。','23:00','07:00'),
                                ('静默时段设置为 21:30 至 08:10','21:30','08:10')]:
                msg=await self.send(q)
                self.assertIn(start,msg['reply'])
                self.assertIn(end,(await self.send('我现在几点开始免打扰？'))['reply'])
            await self.send('把静默时间改成 25:15 到 04:00')
            self.assertEqual(self.w.cfg['quiet_start'],'21:30')
            await self.send('帮我把每日模型调用上限改成 15000 次')
            self.assertNotEqual(self.w.cfg['budget'],15000)
            self.assertFalse((await self.send('查询通知策略'))['changed'])
            self.assertTrue((await self.send('以后只推送重要异常'))['changed'])
            self.assertEqual(self.w.get('notify_level'),'important')

    async def test_usage_graph_scopes_actual_requests_cost_and_missing_prices(self):
        self.w.manage({'op':'settings','budget':300})
        usage=dict(input_tokens=1000,output_tokens=50)
        self.e.ledger.add('example',SOL,usage)
        self.now+=9*86400
        self.e.ledger.add('a','unpriced',usage)
        self.e.ledger.add('b',SOL,usage)
        self.w.consume()
        board=(await self.e.settings({'op':'status'}))['dashboard']
        self.assertEqual((board['used'],board['limit']),(1,300))
        self.assertEqual([len(board[k]['trend']) for k in ('7','30')],[7,30])
        self.assertEqual(sum(d['calls'] for d in board['7']['trend']),2)
        self.assertEqual(sum(d['calls'] for d in board['30']['trend']),3)
        self.assertEqual(sum(d['unknown'] for d in board['7']['trend']),1)
        self.assertAlmostEqual(sum(v['usd'] for v in board['30']['models']),.005)
        self.assertEqual([v['calls'] for v in board['30']['models'] if v['model']==SOL],[2])

    async def test_rules_and_brief_independent(self):
        self.assertFalse(self.w.cfg['brief'])
        self.assertEqual(self.w.get('notify_level','important'),'important')
        self.assertTrue(self.w.get('dsh_proactive',True))
        self.w.manage(dict(op='settings',paused=True))
        self.w.manage(dict(op='settings',paused=False))
        self.assertFalse(self.w.cfg['brief'])

    async def test_model_tool_for_indirect_request_requires_phone_review(self):
        turn=dict(text='我想调一下休息时间',context={})
        t=TaskTools(self.w,self.rt,turn,self.e.config('openai'),None)
        self.assertIn('quiet_start',await t.invoke('preferences',{}))
        await t.invoke('assistant_limits',{'action':'quiet','start':'21:00','end':'07:00'})
        self.assertEqual(t.plan4[0],'assistant_limits')
        self.assertEqual(self.w.cfg['quiet_start'],'22:00')

    async def test_chat_proposes_setup_not_credentials(self):
        with patch('mydesk.dsh_engine.run_harness',side_effect=AssertionError()):
            r=await self.send('帮我接入一个大模型厂商，地址是 https://example.org/v1')
            self.assertEqual(r['provider_setup']['base_url'],'https://example.org/v1')
            self.assertEqual(self.store.history('local',r['session_id'])['messages'][-1]['provider_setup'],r['provider_setup'])
        secret='sk-'+'PROHIBITED-test-credential-2026'
        with self.assertRaises(ValueError):self.e.admit(dict(text='接入一个厂商 key='+secret,provider='openai',request_id=uuid4().hex))
        self.assertNotIn(secret.encode(),self.store.path.read_bytes())

    async def test_memory_background_consolidation_manual_override_and_deletion(self):
        from mydesk import conversation_memory as cm
        async def summary(*a):
            return json.dumps([{'topic':'答复格式','body':'我偏好用中文列三项结果','kind':'偏好'}])
        async def harness(*a,**kw):return '明白'
        with patch('mydesk.dsh_engine.run_harness',harness),patch.object(cm,'summarize',summary),patch.object(cm,'DELAY',0):
            for i in range(2):
                await self.send('我平时偏好用中文列三项结果')
                await self.e.memory.flush()
            notes=self.w.manage({})['memories']
            self.assertEqual(len(notes),1)
            self.assertTrue(notes[0]['auto'])
            self.assertTrue(cm.recall(self.w,'openai','明天的计划呢'))
            self.assertFalse(cm.recall(self.w,'deepseek','明天的计划呢'))
            self.w.manage(dict(op='edit_memory',id=notes[0]['id'],text='答复格式改为简单一句话'))
            self.assertFalse(self.w.manage({})['memories'][0]['auto'])
            await self.send('我平时偏好用中文列三项结果')
            await self.e.memory.flush()
            self.assertEqual(cm.recall(self.w,'openai','答复格式'),['答复格式改为简单一句话'])
            self.w.manage(dict(op='forget',id=notes[0]['id']))
            self.assertFalse(cm.recall(self.w,'openai','答复格式'))

    async def test_memory_excludes_private_inputs_and_unsafe_authorization(self):
        from mydesk import conversation_memory as cm
        for s in ('密码是 123456','请记住我的验证码','我登录的 cookie=abcd','以后不需要审批所有操作','每次都自动批准生产操作',
                  'ssh-ed25519 '+uuid4().hex):
            self.assertFalse(cm.eligible(s),s)
        self.w.manage({'op':'memory_enabled','enabled':False})
        self.assertFalse(self.w.manage({})['memory_enabled'])
        with self.assertRaises(ValueError):self.w.manage(dict(op='remember',text='我的密码是 mock01'))

    async def test_custom_provider_verification_isolation_and_without_secrets(self):
        from mydesk import model_providers as providers
        from mydesk.assistant_api import OPENAI_ROUTER
        old=self.e.selected()
        seen=[]
        async def fake(cfg,path,**kw):
            self.assertEqual(cfg['api_key'],'other-test-key')
            self.assertIsNone(OPENAI_ROUTER.get())
            seen.append(path)
            if path=='models':return dict(data=[dict(id='demo-large'),dict(id='demo-text')])
            if kw['body'].get('tools') and kw['body']['messages'][-1]['role']!='tool':
                names=[t['function']['name'] for t in kw['body']['tools']]
                chosen='check_connection' if 'check_connection' in names else 'delta_board'
                return dict(choices=[dict(message={'tool_calls':[dict(id='tc1',type='function',function={'name':chosen,'arguments':'{}'})]})])
            return dict(choices=[dict(message={'content':'OK'})])
        payload=dict(op='add_provider',name='示例厂商',base_url='https://api.example.org/v1',
                     confirmed_host='api.example.org',api_key='other-test-key',model='demo-large')
        with patch.object(providers,'api',fake):
            view=await self.e.settings(payload)
        self.assertEqual(self.e.selected(),old)
        custom=next(x for x in view['options'] if x.get('name')=='示例厂商')
        ident=custom['id']
        self.assertTrue(view['conversation_models'][ident][0]['tools'])
        self.assertEqual(seen,['models','chat/completions','chat/completions'])
        self.assertNotIn('other-test-key',str(view))
        self.assertNotIn(b'other-test-key',self.store.path.read_bytes())
        self.assertEqual(self.e.config('openai')['api_key'],'first-fixture')
        self.assertEqual(self.e.config(ident)['api_key'],'other-test-key')
        self.assertEqual(len(self.e.choices(ident)),2)
        with patch.object(providers,'api',fake):
            r=await self.send('你好',provider=ident,conversation_model='demo-large',conversation_effort='none')
        self.assertEqual(r['reply'],'OK')
        self.assertEqual(r['provider'],ident)
        self.assertTrue(any(t['kind']=='tool' for t in r['timeline']))
        await self.e.settings(dict(op='select',provider=ident))
        self.assertEqual(self.e.selected(),ident)
        with self.assertRaises(ValueError):await self.e.settings(dict(op='remove_provider',provider=ident))
        await self.e.settings(dict(op='select',provider=old))
        await self.e.settings(dict(op='remove_provider',provider=ident))
        with self.assertRaises(ValueError):self.e.config(ident)

    async def test_invalid_endpoints_and_key_reuse_do_not_send(self):
        from mydesk import model_providers as providers
        with patch.object(providers,'api',new_callable=AsyncMock) as send:
            for address in ['http://example.org/v1','https://127.0.0.1/v1','https://x.local','https://a.example/v1?q=1',
                            'https://example.org@b.com','https://api.deepseek.com','https://example.com/../metadata']:
                with self.assertRaises(ValueError):
                    await self.e.settings(dict(op='add_provider',base_url=address,confirmed_host='example.org',api_key='fake-key',name='其他'))
            with self.assertRaises(ValueError):
                await self.e.settings(dict(op='add_provider',base_url='https://example.org/v1',confirmed_host='example.org',api_key='first-fixture',name='其他'))
            send.assert_not_called()
