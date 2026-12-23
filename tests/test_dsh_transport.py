import unittest
from unittest.mock import AsyncMock
from mydesk.assistant_store import DEFAULTS


class Transport(unittest.IsolatedAsyncioTestCase):
    def test_native_openai_tool_stream(self):
        from mydesk.dsh_transport import request_body,text_delta
        packet=dict(input=[dict(role='user',content=[dict(type='input_text',text='测试')])],
            tools=[dict(name='mcp__mydesk__test',type='function'),dict(name='bash',type='function')])
        r=request_body(DEFAULTS,'openai',packet,{'mime':'image/jpeg','data':'YQ=='})
        self.assertNotIn('messages',r)
        self.assertFalse(r['store'])
        self.assertEqual(len(r['tools']),1)
        self.assertIn('input_image',str(r))
        self.assertEqual(text_delta(dict(type='response.output_text.delta',delta='test')),'test')
        self.assertEqual(text_delta(dict(type='response.reasoning.delta',delta='hidden')),'')
    def test_cannot_override_model_or_leak_to_other_endpoint(self):
        from mydesk.dsh_transport import request_body
        body=dict(model='bad',messages=[dict(role='user',content='test')],stream=False,
                  store=True,tools=[],metadata={'key':'secret'},api_key='secret',max_tokens=50)
        out=request_body(DEFAULTS,'openai',body,None)
        self.assertEqual(out['model'],DEFAULTS['model'])
        self.assertFalse(out['store'])
        self.assertTrue(out['stream'])
        self.assertNotIn('secret',str(out))
        deep=dict(DEFAULTS,base_url='https://api.deepseek.com',model='deepseek-flash')
        with self.assertRaises(ValueError):request_body(deep,'openai',body,None)
        with self.assertRaises(ValueError):request_body(DEFAULTS,'deepseek',body,None)
        self.assertNotIn('store',request_body(deep,'deepseek',body,None))

    def test_tool_calls_are_explicit(self):
        from mydesk.dsh_transport import request_body
        body=dict(messages=[dict(role='user',content='test')],tools=[
            {'type':'function','function':{'name':'bash'}},
            {'type':'function','function':{'name':'mcp__mydesk__inventory'}}])
        img={'mime':'image/png','data':'YWJj'}
        out=request_body(DEFAULTS,'openai',body,img)
        self.assertEqual(len(out['tools']),1)
        self.assertIn('data:image/png;base64,YWJj',str(out['messages']))
        self.assertNotIn('data:image',str(body))
        self.assertNotIn('bash',str(out))

    def test_only_answer_is_displayed(self):
        from mydesk.dsh_transport import text_delta
        self.assertEqual(text_delta({'choices':[{'delta':{'reasoning_content':'internal'}}]}),'')
        self.assertEqual(text_delta({'choices':[{'delta':{'content':'你好'}}]}),'你好')
