import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock,patch
from mydesk.steward import Watch

class Chat(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from mydesk.steward_chat import Operator
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        path=Path(self.tmp.name)
        self.w=Watch(path,{'beijing':'a','la':'b'})
        self.addCleanup(self.w.db.close)
        self.w.report('a',dict(id='beijing',timestamp=self.w.now(),metrics={'cpu':3,'ram':32,'disk':80},
              services=[{'name':'web','status':'up','kind':'docker','errors':{'timeout':3}}],
              sites=[{'name':'nav','status':'up','latency_ms':91}]))
        rt=AsyncMock()
        rt.config={'timezone':'Asia/Shanghai'}
        rt.snapshot.return_value={'reminders':[],'attention':[],'tasks':[],'feeds':{},'inbox':{}}
        self.a=Operator(rt,path,self.w)
        self.rt=rt
        self.seq=0
        self.sid=''
    async def chat(self,text):
        self.seq+=1
        answer=await self.a.request('mydesk','chat',dict(text=text,request_id=f'chat_test_{self.seq}',session_id=self.sid))
        self.sid=answer['session_id']
        return answer
    async def test_follow_up_and_no_model(self):
        self.assertIn('web',(await self.chat('北京有哪些容器'))['reply'])
        self.assertIn('北京',(await self.chat('那昨天呢'))['evidence'])
        self.assertIn('nav',(await self.chat('nav 为什么打不开'))['reply'])
        self.rt.command.assert_not_called()
    async def test_no_arbitrary_actions(self):
        self.assertFalse((await self.chat('重启北京的所有容器'))['changed'])
        self.rt.command.assert_not_called()

    async def test_scheduled_brief_not_confused_with_reminder(self):
        with patch('mydesk.assistant.Assistant._execute',return_value={'reply':'reminder'}) as orig:
            self.assertEqual((await self.chat('创建提醒明天10点检查服务器'))['reply'],'reminder')
            orig.assert_awaited_once()
        self.assertIn('北京',(await self.chat('机器还好吗'))['reply'])
    async def test_brief(self):
        self.assertIn('08:30',(await self.chat('每天早上8:30给我发简报'))['reply'])
        self.assertEqual(self.w.cfg['brief_time'],'08:30')
        self.assertIn('今天',(await self.chat('我今天要做什么'))['reply'])
        self.assertIn('已记住',(await self.chat('记住，导航站就是 nav'))['reply'])
        self.assertEqual(len(self.w.manage({})['memories']),1)

    async def test_specific_source_and_preferences(self):
        self.w.put('tasks',[dict(name='测试工作流',detail='第 5 步失败。网络超时',id='x',available=False)])
        self.assertIn('第 5 步',(await self.chat('WorkBuddy 为什么失败了'))['evidence'])
        self.assertIn('web',(await self.chat('我的机器都部署了哪些项目'))['reply'])
        await self.chat('记住，导航站就是 nav')
        self.assertIn('导航站',(await self.chat('你记住了什么'))['reply'])
