import unittest,json
from mydesk.dsh_transport import NativeCalls, request_body
from mydesk.assistant_store import DEFAULTS

class NativeBridge(unittest.TestCase):
    def test_exact(self):
        calls=NativeCalls()
        calls.record({'type':'response.output_item.done','item':dict(type='function_call',name='bash',call_id='a',arguments='{"command":"id"}')})
        self.assertIsNone(calls.take('b','bash'))
        self.assertEqual(calls.take('a','bash'),{'command':'id'})
        self.assertIsNone(calls.take('a','bash'))

    def test_delta(self):
        calls=NativeCalls()
        for x in [dict(id='a',index=0,function=dict(name='bash',arguments='{"command":')),dict(index=0,function=dict(arguments='"date"}'))]:
            calls.record(dict(choices=[dict(delta=dict(tool_calls=[x]))]))
        self.assertEqual(calls.take('a','bash'),{'command':'date'})

    def test_opt_in(self):
        packet=dict(input=[dict(role='user',content='hi')],tools=[dict(name=n,type='function') for n in ['bash','plugin_manager','mcp__mydesk__sample','read']])
        result=request_body(DEFAULTS,'openai',packet,None,True)
        self.assertEqual([t['name'] for t in result['tools']],['bash','mcp__mydesk__sample','read'])
