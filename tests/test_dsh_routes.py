import unittest
from unittest.mock import patch
from mydesk.assistant_store import DEFAULTS

class Routes(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from mydesk.dsh_routes import Router
        self.paths=[dict(port=17901+i,name='line'+str(i)) for i in range(3)]
        self.alive=[True]*3
        self.events=[]
        async def probe(p):
            return 800 if self.alive[p-17901] else None
        self.r=Router(self.paths,lambda *a:self.events.append(a),probe)
        self.cfg=dict(DEFAULTS)

    async def test_switch_and_restore(self):
        await self.r.check(True)
        self.assertEqual(self.r.select(self.cfg),'http://127.0.0.1:17901')
        self.alive[0]=False
        await self.r.check()
        self.assertEqual(self.r.current,0)
        await self.r.check()
        self.assertEqual(self.r.current,1)
        self.alive[0]=True
        for i in range(2):
            await self.r.check()
            self.assertEqual(self.r.current,1)
        await self.r.check()
        self.assertEqual(self.r.current,0)
        self.assertEqual(len(self.events),2)

    async def test_no_credential_leak_or_provider_change(self):
        for url in ('https://api.deepseek.com','https://api.openai.com.attacker.invalid/v1'):
            self.assertEqual(self.r.select(dict(self.cfg,base_url=url)),self.cfg['proxy'])
        self.assertEqual(self.r.select(dict(self.cfg,proxy='')),'')
        self.alive[:]=[False]*3
        await self.r.check()
        await self.r.check()
        self.assertTrue(self.r.outage)
        self.assertTrue(self.r.select(self.cfg).startswith('http://127.0.0.1:'))
        self.assertEqual(len(self.events),1)
        self.alive[2]=True
        await self.r.check()
        self.assertFalse(self.r.outage)
        self.assertEqual(self.r.current,2)

    async def test_no_unapproved_ports(self):
        from mydesk.dsh_routes import Router
        with self.assertRaises(ValueError):
            Router([dict(port=443,name='x')],print)

    async def test_manual_probe_does_not_affect_failure_count(self):
        self.alive[0]=False
        await self.r.check(True,manual=True)
        await self.r.check()
        self.assertEqual(self.r.current,0)
        self.assertEqual(self.r.paths[0]['fail'],1)
