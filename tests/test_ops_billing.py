import tempfile, unittest
from pathlib import Path
from unittest.mock import AsyncMock,patch
from mydesk.steward_server import Service

class Costs(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from mydesk.billing import Ledger
        d=tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.s=Service(Path(d.name),Path(d.name),{},'alice',bridge=Path(d.name))
        self.addAsyncCleanup(self.s.close)
        self.s.assistant.store.save('alice',dict(model='gpt-6.2-sol',base_url='https://api.openai.com/v1',proxy='',api_key='fake'))
        self.e=self.s.engine
    async def test_rates(self):
        from mydesk.billing import bill
        usage=dict(input_tokens=1000,input_tokens_details=dict(cached_tokens=400),output_tokens=200,output_tokens_details=dict(reasoning_tokens=100))
        self.assertAlmostEqual(bill('gpt-6.2-sol',usage)[3],.00324)
        self.assertAlmostEqual(bill('gpt-6.2-sol',dict(input_tokens=300000,output_tokens=1000))[3],1.215)
        self.assertIsNone(bill('custom',usage)[3])
    async def test_switch(self):
        p=await self.e.settings(dict(op='tune',provider='openai',model='gpt-6-luna',effort='high'))
        self.assertEqual(p['effort'],'high')
        self.assertEqual(self.e.config('openai')['model'],'gpt-6-luna')
        with self.assertRaises(ValueError):await self.e.settings(dict(op='tune',provider='openai',model='gpt-6.2-sol',effort='none'))
        self.assertEqual(self.e.config('openai')['model'],'gpt-6-luna')
    async def test_ledger(self):
        l=self.e.ledger
        for n in (1,2):l.add('test','gpt-6.2-sol',dict(input_tokens=n*100,output_tokens=20))
        l.add('test','extra',{})
        self.assertEqual(l.total('test')['input'],300)
        self.assertEqual(l.total('test')['unknown'],1)
        self.assertAlmostEqual(l.total('test')['usd'],.001)
        self.assertEqual((await self.e.settings({}))['cost']['today']['calls'],3)
