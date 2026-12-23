import json
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock,patch

class Diagnosis(unittest.IsolatedAsyncioTestCase):
    async def test_limited_workflow_hints(self):
        from mydesk.recovery import diagnostics
        from mydesk.github_checkins import CheckinGitHub, task_binding
        task=dict(adapter='workflow',owner='owner',repo='task',name='test',workflow='test.yml',ref='main',token='redacted')
        rt=SimpleNamespace(config=dict(github_tasks=dict(w=task)),session=None)
        item=dict(id='github.w.'+task_binding(task),run_id='1221',attempt=1,status='failed',reason='unknown',
                  detail='工作流失败',available=False,retryable=False)
        job=dict(id=111,conclusion='failure',steps=[dict(number=5,conclusion='failure',name='sensitive')])
        with patch('mydesk.recovery.inspect_tasks',side_effect=lambda _: [dict(item)]),\
             patch.object(CheckinGitHub,'request',return_value={'jobs':[job]}) as api,\
             patch.object(CheckinGitHub,'job_log',return_value='Cookie=sensitive\nnetwork timeout\n') as log:
            result=(await diagnostics(rt))[0]
            self.assertIn('第 5 步',result['detail'])
            self.assertIn('网络',result['detail'])
            self.assertFalse(result['retryable'])
            self.assertNotIn('sensitive',json.dumps(result))
            self.assertEqual(result,(await diagnostics(rt))[0])
            api.assert_awaited_once()
            log.assert_awaited_once()
            item.update(attempt=2)
            log.return_value='Please login again. Session expired.'
            second=(await diagnostics(rt))[0]
            self.assertIn('登录',second['detail'])
            self.assertFalse(second['available'])
            item.update(attempt=3)
            api.side_effect=TimeoutError()
            self.assertEqual((await diagnostics(rt))[0]['status'],'failed')
