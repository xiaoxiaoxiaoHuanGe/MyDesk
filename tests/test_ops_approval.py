import unittest,tempfile,asyncio
from pathlib import Path
from unittest.mock import AsyncMock,patch
from uuid import uuid4
from mydesk.steward_server import Service
from mydesk.operations import intent

class Approval(unittest.IsolatedAsyncioTestCase):
    async def test_signed_flow(self):
        from mydesk.operations import perform
        from deploy.myagent.host_ops import Broker,sign
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)
            server=Service(p,p,{},'me',bridge=p)
            b=Broker(p,b'test')
            async def relay(data,timeout):return b.handle(data)
            try:
                with patch('mydesk.operations.rpc',relay),patch('deploy.myagent.host_ops.plan',return_value={'description':'目标：demo'}),patch('deploy.myagent.host_ops.execute',return_value='成功') as executor:
                    for approve,proof,count in [(False,True,0),(True,False,0),(True,True,1)]:
                        rid=uuid4().hex
                        e=server.engine
                        await e.request('start',dict(text='帮我部署 https://github.com/example/demo 到北京服务器',provider='openai',request_id=rid))
                        for _ in range(40):
                            s=e.status(rid)
                            if s['state']=='approval':break
                            await asyncio.sleep(.025)
                        self.assertEqual(s['state'],'approval')
                        aid=s['approval_id']
                        self.assertNotIn('proof',str(s))
                        await e.request('decision',dict(request_id=rid,approval_id=aid,approve=approve,_ops_proof=sign(b'test',rid,aid) if proof else ''))
                        for _ in range(40):
                            if rid not in e.active:break
                            await asyncio.sleep(.025)
                        self.assertEqual(executor.call_count,count)
                        self.assertEqual(e.status(rid)['changed'],bool(count))
            finally:await server.close()

    def test_repair_host_service(self):
        from deploy.myagent import host_ops
        # Cover both branches without relying on the runner's init system or /etc.
        with patch.object(host_ops,'run',return_value='failed\n203'), \
                patch.object(host_ops,'Path') as probe, \
                patch.object(host_ops.repair_host,'proposal',return_value={'action':'motd','description':'203/EXEC'}) as proposal:
            probe.return_value.exists.return_value=False
            info=host_ops.plan(intent('修复 motd-news.service'))
            self.assertEqual(info['action'],'recover_unit')
            self.assertIn('203',info['description'])
            proposal.assert_not_called()
            probe.return_value.exists.return_value=True
            self.assertEqual(host_ops.plan(intent('修复 motd-news.service'))['action'],'motd')
            proposal.assert_called_once_with(host_ops.run)
        with self.assertRaises(ValueError):
            host_ops.plan(intent('修复 ssh.service'))

    def test_ambiguous_and_special_urls(self):
        for q in ['先别部署 https://github.com/foo/repo','https://github.com/foo/repo?key=secret 部署',
                  'https://github.com/foo/repo 和 https://github.com/foo/repo2 帮我部署']:
            self.assertIsNone(intent(q))
