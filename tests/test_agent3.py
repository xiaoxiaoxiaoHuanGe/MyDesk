import tempfile,unittest,asyncio
from pathlib import Path
from unittest.mock import AsyncMock
from mydesk import investigation as inv
from mydesk.steward import Watch

class Agent3(unittest.IsolatedAsyncioTestCase):
    def test_patch(self):
        from deploy.myagent.project_scope import edit
        self.assertEqual(edit('/app/test.py','port = 3','3','8'),'port = 8')
        for args in [('/etc/passwd','x','x','y'),('/app/a.py','x = 3','3','('),('/app/x.json','{}','{','3'),('/app/x.py','a=a','a','b'),('/app/../a.py','1','1','2')]:
            with self.assertRaises(ValueError):edit(*args)

    def test_failed_unit_evidence(self):
        from deploy.myagent import node
        from unittest.mock import patch
        with patch.object(node.subprocess,'check_output',return_value=b'Result=exit-code\nExecMainStatus=13\nRequires=network.target test.service\nEnvironment=SECRET\n'):
            detail=node.failed_unit('test.service')
            self.assertEqual(detail['exit_code'],13)
            self.assertNotIn('SECRET',str(detail))
            self.assertIn('network.target',detail['requires'])
            self.assertEqual(node.failed_unit('--help'),{})

    async def test_script_with_snapshot(self):
        from mydesk.fieldwork import analyze
        from types import SimpleNamespace
        import json
        runner=AsyncMock(return_value=dict(exit=0,output='{"status":"low"}'))
        self.w.tokens={'la':'node'}
        self.w.report('node',dict(id='la',metrics={'cpu':2,'token':'private'},timestamp=self.w.now(),services=[],sites=[]))
        t=SimpleNamespace(w=self.w,runner=runner,observed={},trace=[])
        result=await analyze(t,dict(host='la',code='print(sample["metrics"]["cpu"])'))
        self.assertNotIn('private',runner.await_args.args[0])
        self.assertIn('cpu',runner.await_args.args[0])
        self.assertEqual(result['exit'],0)
        with self.assertRaises(ValueError):await analyze(t,dict(host='beijing',code='print(1)'))

    async def test_tool_scope(self):
        from mydesk.dsh_tools import TaskTools
        t=TaskTools(self.w,AsyncMock(),dict(text='只查这个自动任务',context={}),{},None)
        self.assertIn('workflow_evidence',[x['name'] for x in t.schemas])
        self.assertNotIn('learn_result',t.visible())
        for q,permit in [('解决自动任务误报，不要重跑签到，不要修改GitHub',True),
                         ('帮我解决签到问题，但不要保存规则',False),('只检查签到，不处理',False)]:
            tools=TaskTools(self.w,AsyncMock(),dict(text=q,context={}),{},None)
            self.assertNotIn('learn_result',tools.visible())
            await tools.invoke('use_tools',dict(group='workflow'))
            self.assertIn('learn_result',tools.visible())
            self.assertIsNone(tools.rule)
        with self.assertRaises(ValueError):await t.invoke('workflow_evidence',dict(name='foreign'))

    def setUp(self):
        d=tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.w=Watch(Path(d.name),{})
        self.addCleanup(self.w.db.close)
        self.item=dict(id='github.demo.hash',name='demo',run_id='123',attempt=1,status='unknown',detail='no receipt',reason='unknown',retryable=False,available=False)
        self.w.tasks([self.item])
        self.data=dict(run_id='123',attempt=1,step='Sync',adapter='workflow',lines=['[10:30:15][账号1] 同步完成 共 23 条'],conclusion='success',complete=True)
    def test_evidence(self):
        separate=dict(self.data,lines=['同步完成','清理缓存失败，不影响结果'])
        self.assertFalse(inv.match(separate,'同步完成'))
        self.assertTrue(inv.match(separate,'同步完成','清理缓存失败'))
        self.assertFalse(inv.match(dict(separate,lines=separate['lines']+['同步失败']),'同步完成','清理缓存失败'))
        self.assertFalse(inv.match(dict(separate,lines=['同步完成','同步失败']),'同步完成','同步失败'))
        self.assertTrue(inv.match(self.data,'同步完成'))
        for delta in [dict(complete=False),dict(conclusion='failure'),dict(lines=['同步完成失败']),dict(lines=['同步完成','同步失败']),dict(lines=['[账号1] 同步完成','[账号2] 超时'])]:
            self.assertFalse(inv.match(dict(self.data,**delta),'同步完成'))
        self.assertFalse(inv.match(self.data,'完成'))
    def test_redact(self):
        out=str(inv.excerpts(['[账号1] 同步完成','token=secretValue 同步完成','https://secretValue.example 同步完成','[账号1] 失败 secretValue@example.com']))
        self.assertNotIn('secretValue',out)
        self.assertIn('同步完成',out)
    async def test_learn_and_recheck(self):
        desk=AsyncMock()
        desk.call.return_value=self.data
        inv.learn(self.w,self.item,self.data,'同步完成')
        result=await inv.reconcile(self.w,desk,[self.item])
        self.assertEqual(result[0]['status'],'success')
        self.assertFalse(result[0]['retryable'])
        self.w.tasks(result)
        self.assertFalse(self.w.current(self.item['id']))
        result=await inv.reconcile(self.w,desk,[dict(self.item,run_id='456')])
        self.assertEqual(result[0]['status'],'unknown')
        self.assertEqual(self.item['status'],'unknown')
    def test_approval_policy(self):
        self.assertFalse(inv.can_write(self.w))
        self.w.put('mode','managed')
        self.assertTrue(inv.can_write(self.w))
        self.w.cfg['paused']=True
        self.assertFalse(inv.can_write(self.w))
