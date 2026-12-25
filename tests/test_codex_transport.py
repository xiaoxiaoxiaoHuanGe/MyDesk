import json
import unittest
from unittest.mock import AsyncMock,Mock
from mydesk.codex_transport import run_native


class Wire:
    def __init__(self):
        self.sent=[]
        self.queue=[]

    async def send_json(self,msg):
        self.sent.append(msg)
        method=msg.get('method')
        if method=='initialize':
            self.queue.append(dict(id=msg['id'],result={}))
        if method in ('thread/start','thread/resume'):
            self.queue.append(dict(id=msg['id'],result={'thread':{'id':'thread1'}}))
        if method=='turn/start':
            self.queue.append(dict(id=msg['id'],result={'turn':{'id':'turn1'}}))
            for i,tid in enumerate(['another','thread1','thread1']):
                self.queue.append(dict(id=100+i,method='item/tool/call',params=dict(threadId=tid,
                    turnId='turn1',callId='same',tool='desk_delta_board',arguments={})))
            self.queue.append(dict(method='item/completed',params=dict(threadId='thread1',turnId='turn1',
                item=dict(type='agentMessage',text='完成',phase='final_answer'))))
            self.queue.append(dict(method='turn/completed',params=dict(threadId='thread1',
                turn=dict(id='turn1',status='completed'))))

    async def receive_json(self,timeout):
        if not self.sent:return dict(cwd='/sessions/abc')
        return self.queue.pop(0)


class CodexTransport(unittest.IsolatedAsyncioTestCase):
    async def run_turn(self,ctx,persistent=True):
        tools=Mock()
        tools.turn={'context':ctx}
        tools.schemas=[dict(name='delta_board',description='test',inputSchema={'type':'object'})]
        tools.invoke=AsyncMock(return_value={'ok':True})
        wire=Wire()
        task=dict(prompt='test',system='instructions',workspace='abc' if persistent else None)
        result=await run_native(wire,task,dict(model='gpt-6.2-sol'),tools,Mock(),None,None,[])
        self.assertEqual(result,'完成')
        tools.invoke.assert_awaited_once_with('delta_board',{})
        self.assertEqual([m['id'] for m in wire.sent if 'error' in m],[100,102])
        return wire.sent

    async def test_resume_keeps_server_decision(self):
        ctx={}
        first=await self.run_turn(ctx)
        self.assertTrue(any(m.get('method')=='thread/start' for m in first))
        ctx['execution_receipt']=dict(approved=False,message='已拒绝')
        second=await self.run_turn(ctx)
        self.assertTrue(any(m.get('method')=='thread/resume' for m in second))
        self.assertIn('已拒绝',json.dumps(second,ensure_ascii=False))

    async def test_review_never_joins_writable_thread(self):
        ctx={}
        await self.run_turn(ctx)
        messages=await self.run_turn(ctx,False)
        self.assertTrue(next(m['params']['ephemeral'] for m in messages if m.get('method')=='thread/start'))
        self.assertEqual(next(m['params']['sandboxPolicy']['type'] for m in messages if m.get('method')=='turn/start'),'readOnly')
