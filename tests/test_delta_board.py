import tempfile
import unittest
from datetime import datetime,timedelta
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock,patch

from mydesk import delta
from mydesk.assistant import Assistant
from mydesk.domain import Desk
from mydesk.dsh_tools import TaskTools
from mydesk.runtime import Runtime


def sample():
    codes=''.join(f'<div class="dp-card-map">地图{i}</div><div class="dp-card-code">000{i}</div>' for i in range(6))
    html=f'<section class="wm-sec--pwd"><div>更新时间：01-01 00:05</div>{codes}</section><div class="wmp-sub">数据更新于 01-01 00:20</div>'
    for level in (1,2,3):
        html+=f'<div class="wmp-block" data-level="{level}">'
        for index,station in enumerate(delta.STATIONS):
            html+=f'<a class="wmp-card" data-total="{level*100+index}" data-hour="{index}"><span class="wmp-place">{station}</span><span class="wmp-name">{station}{level}</span></a>'
        html+='</div>'
    return html


class DeltaTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        self.now=datetime(2026,1,1,0,26,tzinfo=delta.ZONE)
        self.rt=Runtime(Desk(self.root/'board.db'),{'timezone':'Asia/Shanghai'},None,AsyncMock())

    async def test_mixed_levels_and_agent(self):
        with patch('mydesk.delta.fetch',AsyncMock(return_value=sample())),patch('mydesk.runtime.now_utc',return_value=self.now):
            await self.rt.refresh_delta()
            async def board():
                return (await self.rt.snapshot())['feeds']['delta']['data']
            self.assertEqual((await board())['total'],1206)
            for place,level in zip(delta.STATIONS,(1,2,3,1)):
                await self.rt.command('delta/level',dict(place=place,level=level))
            with self.assertRaises(ValueError):
                await self.rt.command('delta/level',dict(place='工作台',level=True))
            tools=TaskTools(SimpleNamespace(tokens=[]),self.rt,dict(context={},text='大坝密码'),{},None)
            result=await tools.invoke('delta_board',{})
            self.assertEqual(result['total'],706)
            self.assertEqual([r['level'] for r in result['selected']],[1,2,3,1])
            self.assertEqual(result['passwords']['rows'][0]['code'],'0000')
            self.assertFalse(result['market']['stale'])
            self.assertIn('00:20',result['market']['at'])

    async def test_offline_and_partial(self):
        with patch('mydesk.delta.fetch',AsyncMock(return_value=sample())):
            cache=await delta.refresh({},self.now)
        with patch('mydesk.delta.fetch',AsyncMock(side_effect=TimeoutError)):
            old=delta.view(await delta.refresh(cache,self.now),{},self.now)
            self.assertEqual(old['total'],1206)
            self.assertTrue(old['market']['stale'])
            self.assertTrue(old['passwords']['stale'])
            self.assertNotIn('total',delta.view(await delta.refresh({},self.now),{},self.now))
        with patch('mydesk.delta.fetch',AsyncMock(return_value=sample().replace('data-total="100"',''))):
            partial=delta.view(await delta.refresh(cache,self.now),{},self.now)
            self.assertTrue(partial['market']['stale'])
            self.assertFalse(partial['passwords']['stale'])
        self.assertTrue(delta.view(cache,{},self.now+timedelta(hours=1))['market']['stale'])
        self.assertEqual(delta.source_time('12-31 23:57',self.now)[:4],'2025')

    async def test_archival_is_reversible_and_atomic(self):
        bot=Assistant(self.rt,self.root)
        for user,id in [('a','session01'),('a','session02'),('b','session03')]:
            turn=bot.store.turn(user,dict(text='hello',request_id=id))
            turn['session_id']=id
            bot.store.finish(turn,dict(reply='ok'))
        with self.assertRaises(ValueError):
            await bot.request('a','archive',dict(ids=['session01','session03'],archived=True))
        self.assertEqual(len((await bot.request('a','history',{}))['sessions']),2)
        for flag in [True,False]:
            await bot.request('a','archive',dict(ids=['session01','session02'],archived=flag))
            self.assertEqual(len((await bot.request('a','history',dict(archived=flag)))['sessions']),2)
            self.assertFalse((await bot.request('a','history',dict(archived=not flag)))['sessions'])
            self.assertEqual((await bot.request('a','history',dict(session_id='session01')))['messages'][-1]['text'],'ok')
