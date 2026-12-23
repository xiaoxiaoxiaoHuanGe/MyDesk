"""Drive the pinned Linux SDK against a fake streaming model. No API key or host network."""
import importlib.util
import json
import os
import socket
import tempfile
import threading
import unittest
from pathlib import Path


class WorkerProfileTest(unittest.TestCase):
    def test_worker_keeps_native_tools(self):
        from deploy.myagent.dsh_worker import overlay
        patch=overlay(9001,'gateway','model-x')
        self.assertFalse({'persistent-bash','persistent-pwsh','tool-fs'}.issubset(
            {r['id'] for r in patch if r.get('disabled')}))
        self.assertNotIn('danger-full-access',json.dumps(patch))
        self.assertIn('127.0.0.1:9001',json.dumps(patch))
        self.assertNotIn('api.openai.com',json.dumps(patch))

    @unittest.skipUnless(importlib.util.find_spec('deepseek_harness') and os.name=='posix','DSH image')
    def test_real_sdk_two_model_requests(self):
        from deploy.myagent.dsh_worker import Worker
        left,right=socket.socketpair()
        with left,right,left.makefile('rwb') as cli:
            left.settimeout(50)
            worker=threading.Thread(target=Worker().serve,args=(right,),daemon=True)
            worker.start()
            def send(data):
                cli.write(json.dumps(data).encode()+b'\n')
                cli.flush()
            send(dict(prompt='read sample',system='Use the test tool',model='sample-llm',
                tools=[dict(name='sample',description='test',inputSchema={'type':'object','properties':{}})]))
            calls=0
            while True:
                msg=json.loads(cli.readline())
                if msg['kind']=='tool':
                    self.assertEqual(msg['name'],'sample')
                    send({'result':'a-unique-result'})
                elif msg['kind']=='model':
                    calls+=1
                    tools={x['function']['name'] for x in msg['body']['tools']}
                    self.assertIn('mcp__mydesk__sample',tools)
                    self.assertTrue({'bash','read','edit','write','apply_patch'}<=tools)
                    if calls==1:
                        delta=dict(role='assistant',content=None,tool_calls=[dict(index=0,id='call_123',type='function',
                            function=dict(name='mcp__mydesk__sample',arguments='{}'))])
                        reason='tool_calls'
                    else:
                        self.assertIn('a-unique-result',json.dumps(msg['body']))
                        delta=dict(role='assistant',content='passed')
                        reason='stop'
                    for d,r in [(delta,None),({},reason)]:
                        send({'chunk':json.dumps(dict(id='fake',created=111,object='chat.completion.chunk',
                            model='sample-llm',choices=[dict(index=0,delta=d,finish_reason=r)]))})
                    send({'done':True})
                elif msg['kind']=='end':
                    self.assertEqual(msg['reply'],'passed')
                    self.assertEqual(calls,2)
                    break
                else:self.fail(str(msg)[:120])
            worker.join(timeout=10)
            self.assertFalse(worker.is_alive())
