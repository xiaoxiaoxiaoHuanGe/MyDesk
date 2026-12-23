import unittest
from unittest.mock import AsyncMock,patch
from types import SimpleNamespace
from mydesk.dsh_tools import TaskTools

class ToolCatalog(unittest.IsolatedAsyncioTestCase):
    def make(self,q,**options):
        return TaskTools(SimpleNamespace(tokens=['beijing','la']),None,dict(context={},text=q),{},None,**options)

    async def test_original_followup(self):
        first=self.make('你现在能为我的腾讯云域名增加一个解析吗')
        second=self.make('增加test3，a类型，ip是北京服务器')
        other=self.make('好的，照刚刚说的办')
        self.assertEqual(first.schemas,second.schemas)
        self.assertEqual(first.schemas,other.schemas)
        self.assertIn('use_tools',second.visible())
        self.assertNotIn('dns_create',second.visible())
        await second.invoke('use_tools',dict(group='dns'))
        self.assertIn('dns_create',second.visible())
        self.assertNotIn('mail',second.visible())
        with patch('mydesk.operations.rpc',AsyncMock(return_value={'default_zone':'example.org','beijing':'192.0.2.1'})) as rpc:
            await second.invoke('server_assets',{})
            await second.invoke('dns_create',dict(zone='example.org',host='test3',type='A',value='192.0.2.1'))
            self.assertEqual(rpc.await_count,1)
            self.assertEqual(rpc.call_args.args[0]['op'],'assets')
        self.assertEqual(second.dns_change['action'],'create')

    async def test_no_automatic_expansion(self):
        a=self.make('增加test3',automatic=True)
        with self.assertRaises(ValueError):await a.invoke('use_tools',dict(group='dns'))
        t=self.make('照办',attachment=True)
        await t.invoke('use_tools',dict(group='dns'))
        self.assertNotIn('dns_create',t.visible())
        with self.assertRaises(ValueError):await t.invoke('use_tools',dict(group='shell'))

    async def test_assets_filter(self):
        from deploy.myagent.host_ops import assets
        with patch.dict('os.environ',{'MYAGENT_SITE_ZONE':'example.org','MYAGENT_PUBLIC_IPV4':'8.8.8.8','MYAGENT_LA_PUBLIC_IPV4':'10.0.0.1','TENCENTCLOUD_SECRET_KEY':'never-share'}):
            self.assertEqual(assets(),{'default_zone':'example.org','beijing':'8.8.8.8'})

    async def test_two_provider_views(self):
        t=self.make('同上')
        def view():
            calls=[dict(type='function',name='mcp__mydesk__'+x['name']) for x in t.schemas]
            chat=[dict(type='function',function=dict(name=x['name'])) for x in calls]
            a=[x['name'] for x in t.model_tools(calls)]
            b=[x['function']['name'] for x in t.model_tools(chat)]
            self.assertEqual(a,b)
            return a
        self.assertIn('mcp__mydesk__use_tools',view())
        self.assertNotIn('mcp__mydesk__dns_create',view())
        await t.invoke('use_tools',dict(group='dns'))
        self.assertIn('mcp__mydesk__dns_create',view())
        await t.invoke('use_tools',dict(group='host'))
        self.assertIn('mcp__mydesk__dns_create',view())
        self.assertIn('mcp__mydesk__la_restart',view())
        self.assertNotIn('mcp__mydesk__mail',view())

    async def test_untrusted_content_cannot_authorize_dns(self):
        t=self.make('按刚才说的办')
        t.untrusted=True
        with patch('mydesk.operations.rpc',AsyncMock()) as rpc:
            with self.assertRaises(ValueError):
                await t.invoke('dns_create',dict(zone='example.org',host='api',type='A',value='192.0.2.1'))
            rpc.assert_not_called()
        self.assertIsNone(t.dns_change)
