import asyncio
import base64
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, AsyncMock
from uuid import uuid4
from aiohttp.test_utils import TestServer, TestClient
from mydesk.steward_server import Service
from mydesk.app import create_app,STATE


@unittest.skipUnless(os.name=='posix','requires Linux domain sockets')
class EndToEnd(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name)
        desk=self.root/'desk'
        link=desk/'myagent-link'
        link.mkdir(parents=True)
        (link/'enabled').touch()
        self.s=Service(self.root/'test-agent',link,{},'mydesk',bridge=self.root)
        await self.s.start(background=False)
        self.addAsyncCleanup(self.s.close)
        self.s.assistant.store.save('mydesk',dict(model='test',proxy='',api_key='example-private-value',base_url='https://api.openai.com/v1'))
        self.client=TestClient(TestServer(create_app(desk,scheduling=False)))
        await self.client.start_server()
        self.addAsyncCleanup(self.client.close)
        self.assertEqual((await self.client.post('/api/assistant/start',json={})).status,401)
        login=json.loads((desk/'local-access.json').read_text())
        credentials=await (await self.client.post('/api/login',json=login)).json()
        self.headers={'X-MyDesk-CSRF':credentials['csrf']}
        self.mock=self.enterContext(patch('mydesk.dsh_engine.run_harness',new_callable=AsyncMock))

    async def post(self,action,**body):
        response=await self.client.post('/api/assistant/'+action,json=body,headers=self.headers)
        self.assertEqual(response.status,200)
        answer=await response.json()
        self.assertNotIn('example-private-value',str(answer))
        return answer

    async def result(self,key):
        for i in range(80):
            r=await self.post('progress',request_id=key)
            if r['state'] in ('done','failed','cancelled','approval'):return r
            await asyncio.sleep(.025)
        self.fail('status timeout')

    async def test_large_attachment_and_history_restoration(self):
        async def run(*args,**kwargs):
            self.assertEqual(len(kwargs['image']['data']),len(image['data']))
            await args[4].invoke('save_file',dict(name='a.txt',content='完整证据'))
            await args[4].invoke('report',dict(content='报告正文'))
            return '图像已分析'
        self.mock.side_effect=run
        image=dict(name='test.jpg',mime='image/jpeg',data=base64.b64encode(b'\xff\xd8\xff'+b'a'*510000).decode())
        self.assertEqual((await self.client.post('/api/assistant/start',json={})).status,403)
        key=uuid4().hex
        await self.post('start',text='查看图片',request_id=key,provider='openai',attachment=image)
        answer=await self.result(key)
        self.assertEqual(answer['reply'],'图像已分析')
        sid=answer['session_id']
        self.assertEqual((await self.post('files',session_id=sid,name='a.txt'))['content'],'完整证据')
        data=await self.post('history',session_id=sid)
        self.assertEqual(data['messages'][-1]['report'],'报告正文')
        self.assertNotIn('AAAA'*100,str(data))
        self.assertNotIn('attachment',answer)

    async def test_new_and_legacy_no_double_execution(self):
        async def run(*args,**kwargs):
            await args[4].invoke('change_reminder',dict(action='create',title='整理',time='30分钟后'))
            return '待核实'
        self.mock.side_effect=run
        key=uuid4().hex
        data=dict(text='30分钟后提醒我整理',provider='openai',request_id=key)
        a,b=await asyncio.gather(self.post('start',**data),self.post('start',**data))
        self.assertEqual(a['session_id'],b['session_id'])
        self.assertTrue((await self.result(key))['changed'])
        old=await self.post('chat',text='我今天要做什么',request_id=uuid4().hex)
        self.assertIn('今天',old['reply'])
        self.mock.assert_awaited_once()
        self.assertEqual(len((await self.client.app[STATE]['runtime'].snapshot())['reminders']),1)
