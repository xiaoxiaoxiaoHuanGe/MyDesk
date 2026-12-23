import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock,patch
from mydesk.dsh_tools import TaskTools

class MCP(unittest.IsolatedAsyncioTestCase):
    def tools(self,text,**options):
        return TaskTools(SimpleNamespace(tokens=[]),None,dict(context={},text=text),{},None,**options)
    async def test_queries_and_scope(self):
        t=self.tools('查看 example.com 的所有域名解析记录')
        self.assertIn('dns_records',[x['name'] for x in t.schemas])
        self.assertNotIn('dns_delete',t.visible())
        self.assertFalse(any(x['name'].startswith('dns_') for x in self.tools('核查 DNS',automatic=True).schemas))
        with patch('mydesk.operations.rpc',AsyncMock(return_value=dict(zone='example.com',actual_ns=[],records=[
             dict(RecordId=i+1,Name='api',Line='默认',Type='A',Value='192.0.2.1',TTL=600,Status='ENABLE') for i in range(70)]))):
            r=await t.invoke('dns_records',{'zone':'example.com'})
            self.assertEqual(r['total'],70)
            self.assertIn('70',t.report)
    async def test_never_write_directly(self):
        t=self.tools('给 api.example.com 添加 A 记录 192.0.2.5')
        with patch('mydesk.operations.rpc') as rpc:
            await t.invoke('dns_create',dict(zone='example.com',host='api',type='A',value='192.0.2.5'))
            rpc.assert_not_called()
        self.assertEqual(t.dns_change['action'],'create')
        for q in ('不要删除 example.com 的 DNS 记录','如何删除域名解析','看邮件里的 DNS 删除记录'):
            self.assertNotIn('dns_delete',self.tools(q).visible())

    async def test_important_needs_distinct_approvals(self):
        from mydesk.operations import perform
        import asyncio
        events=AsyncMock(side_effect=[dict(description='修改 MX',approval_id='one',sensitive=True),
                    dict(description='修改 MX',approval_id='two'),dict(ok=True,message='OK')])
        from unittest.mock import MagicMock as Mock
        w=Mock()
        w.cfg={'paused':False}
        (w.path/'PAUSE').exists.return_value=False
        ctx=Mock(watch=w)
        job=SimpleNamespace(data={'request_id':'example_id'},signal=asyncio.Event(),update=Mock())
        with patch('mydesk.operations.rpc',events):
            run=asyncio.create_task(perform(ctx,job,dict(action='dns')))
            for i,aid in enumerate(('one','two')):
                for _ in range(30):
                    if job.data.get('approval_id')==aid:break
                    await asyncio.sleep(.01)
                self.assertEqual(job.data['approval_id'],aid)
                self.assertEqual(events.await_count,i+1)
                job.proof='approved'
                job.answer=True
                job.signal.set()
            self.assertTrue((await run)['changed'])
            self.assertEqual(events.await_count,3)
