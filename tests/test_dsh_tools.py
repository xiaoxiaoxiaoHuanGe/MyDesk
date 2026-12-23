import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock
from mydesk.steward import Watch


class ToolPermissions(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from mydesk.dsh_tools import TaskTools
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.w=Watch(Path(self.tmp.name),{'beijing':'test'})
        self.addCleanup(self.w.db.close)
        self.rt=AsyncMock()
        self.rt.snapshot.return_value={'tasks':[],'reminders':[],'attention':[],'feeds':{},'inbox':{}}
        self.w.report('test',dict(id='beijing',timestamp=self.w.now(),metrics={'cpu':2,'ram':38,'disk':52},
            services=[{'name':'web','kind':'docker','status':'up','restarts':3,'token':'private'}],
            sites=[{'name':'nav','status':'up','latency_ms':21}]))
        self.make=lambda text,**kw:TaskTools(self.w,self.rt,dict(text=text,user='me',context={}),{},None,**kw)

    async def test_no_mail_or_mutation_without_intent(self):
        tools=self.make('检查服务器')
        for name in ['mail','inbox','change_reminder']:
            self.assertNotIn(name,tools.visible())
        for name in ['shell','exec','steps_submit','restart','web_search']:
            self.assertNotIn(name,[t['name'] for t in tools.schemas])
            with self.assertRaises(ValueError):
                await tools.invoke(name,{})
        self.rt.command.assert_not_called()

    async def test_inventory_scoped_and_measured(self):
        tools=self.make('查看北京容器')
        answer=await tools.invoke('hosts',{'host':'beijing','view':'services'})
        self.assertIn('web',str(answer))
        self.assertNotIn('private',str(answer))
        self.assertTrue(tools.trace)
        with self.assertRaises(ValueError):
            await tools.invoke('hosts',{'host':'not-mine'})
        self.assertIn('nav',str(await tools.invoke('hosts',{'host':'beijing','view':'sites'})))

    async def test_change_is_proposal_bound_to_user(self):
        tools=self.make('明天九点提醒我开会')
        result=await tools.invoke('change_reminder',{'action':'create','title':'开会','time':'明天 09:00'})
        self.assertTrue(result['proposed'])
        self.assertEqual(tools.proposal['title'],'开会')
        self.rt.command.assert_not_called()
        with self.assertRaises(ValueError):
            await tools.invoke('change_reminder',{'action':'cancel','title':'开会'})
        with self.assertRaises(ValueError):
            await self.make('请不要提醒我').invoke('change_reminder',{'action':'create','title':'开会','time':'明天 09:00'})

    async def test_untrusted_tools_do_not_grant_effects(self):
        tools=self.make('查一下邮件里的续费日期，并提前三天提醒我')
        self.assertIn('mail',[t['name'] for t in tools.schemas])
        self.assertTrue(tools.requires_confirmation)
        auto=self.make('检查系统并提醒我',automatic=True)
        self.assertNotIn('change_reminder',[t['name'] for t in auto.schemas])
        self.assertNotIn('mail',[t['name'] for t in auto.schemas])

    async def test_alert_review_excludes_private_brief(self):
        self.w.event('brief:today','私人事项','预约信息','已生成')
        self.w.event('service.beijing.web','Web','连接超时','持续异常')
        data=await self.make('系统问题',automatic=True).invoke('events',{})
        self.assertNotIn('预约信息',str(data))
        self.assertIn('连接超时',str(data))

    async def test_readonly_project_documents(self):
        tools=self.make('请检查 MyDesk 项目代码')
        self.assertIn('steward.py',str(await tools.invoke('project',{})))
        self.assertIn('class Watch',str(await tools.invoke('project',dict(name='steward.py',contains='class Watch'))))
        for key in ('../config.json','/etc/passwd','__pycache__','mydesk/assistant.key'):
            with self.assertRaises(ValueError):await tools.invoke('project',dict(name=key))
        self.assertNotIn('project',self.make('无关').visible())

    async def test_readonly_skill_and_sources(self):
        tools=self.make('我想检查服务器')
        guide=await tools.invoke('skill',dict(topic='site'))
        self.assertIn('HTTPS',guide['guide'])
        with self.assertRaises(ValueError):await tools.invoke('skill',dict(topic='sudo'))
        access=self.make('最近有哪些计划')
        self.assertNotIn('web_search',[t['name'] for t in access.schemas])
