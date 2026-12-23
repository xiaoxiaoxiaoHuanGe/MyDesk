import asyncio
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock,patch
from mydesk.steward_server import Service

class ServiceTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path=Path(tmp.name)
        self.s=Service(self.path,self.path,{},'test',bridge=self.path)
        self.addAsyncCleanup(self.s.close)
        self.s.assistant.store.save('test',dict(base_url='https://api.openai.com/v1',model='test',api_key='fake',proxy=''))
        self.query=lambda action,body:self.s.request(dict(op='request',user='test',payload=body,action=action))
    async def test_only_mydesk_session(self):
        with self.assertRaises(ValueError):
            await self.s.request(dict(op='request',user='other',action='engine',payload={}))
        info=await self.query('engine',{})
        self.assertEqual(info['provider'],'openai')
        self.assertTrue(info['options'][0]['configured'])
        self.assertFalse(info['options'][1]['configured'])
        self.assertTrue(info['proactive'])
        self.assertFalse((await self.query('engine',dict(op='proactive',enabled=False)))['proactive'])
        self.assertNotIn('fake',str(info))
    async def test_incident_auto_readonly(self):
        self.s.w.event('offline:test','test','test','待核实',active=True)
        async def answer(*args):
            ts=args[4]
            self.assertNotIn('change_reminder',[r['name'] for r in ts.schemas])
            await ts.invoke('events',{})
            return '请复查上报延迟'
        with patch('mydesk.dsh_engine.run_harness',side_effect=answer) as run:
            self.s.engine.suggest()
            await self.s.engine.advice
            self.s.engine.suggest()
            run.assert_awaited_once()
        self.assertIn('请复查上报延迟',str(self.s.w.events()))

    async def test_live_health_rejects_unreachable_runtime(self):
        with self.assertRaises(ValueError):
            await self.s.request(dict(op='health'))

    async def test_only_engine_can_consume_secret(self):
        with patch('mydesk.dsh_engine.complete',new_callable=AsyncMock) as verify:
            result=await self.query('engine',dict(op='save_deepseek',model='deepseek-flash',api_key='test-secret-alt'))
            self.assertEqual(result['provider'],'openai')
            self.assertNotIn('test-secret-alt',str(result))
            cfg=verify.await_args.args[0]
            self.assertEqual(cfg['base_url'],'https://api.deepseek.com')
            self.assertEqual(cfg['proxy'],'')
            self.assertEqual(self.s.engine.config('openai')['api_key'],'fake')
            self.assertEqual(self.s.engine.config('deepseek')['api_key'],'test-secret-alt')

    async def test_early_pause_never_starts_new_review(self):
        self.s.w.manage(dict(op='settings',paused=True))
        self.s.w.event('offline:la','主机','异常','待核实',active=True)
        self.s.engine.suggest()
        self.assertIsNone(self.s.engine.advice)
