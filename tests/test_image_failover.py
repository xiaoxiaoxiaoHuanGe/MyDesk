"""No real image requests. Exercise the provider boundary and the durable job receipt."""
import asyncio
from contextlib import asynccontextmanager
import json
import unittest
from unittest.mock import AsyncMock, patch
import aiohttp

from mydesk import assistant_api as http
from mydesk.assistant_store import DEFAULTS
from mydesk.dsh_routes import Router
from mydesk.dsh_transport import stream_model


class Body:
    def __init__(self, data):
        self.data = data

    async def iter_chunked(self, size):
        if isinstance(self.data, Exception):
            raise self.data
        yield self.data

    def __aiter__(self):
        return self.iter_chunked(4096)


class Response:
    def __init__(self, status=200, data=None, **headers):
        self.status = status
        self.headers = headers
        self.content = Body(json.dumps(data or {}).encode() if isinstance(data, (dict, type(None))) else data)


def refused():
    return aiohttp.ClientConnectorError(None, ConnectionRefusedError("test only"))


class ProviderTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.cfg = dict(DEFAULTS, api_key='test-credential')
        self.probe = AsyncMock(side_effect=lambda port: None if port == 17902 else 80)
        self.router = Router([dict(port=17901+i, name='test'+str(i)) for i in range(3)],
                             lambda *a: None, self.probe)
        await self.router.check(full=True)
        token = http.OPENAI_ROUTER.set(self.router)
        self.addCleanup(http.OPENAI_ROUTER.reset, token)
        self.calls = []
        self.queue = []
        test = self

        @asynccontextmanager
        async def fake_request(*args, **kwargs):
            test.calls.append(kwargs)
            item = test.queue.pop(0)
            if isinstance(item, Exception):
                raise item
            yield item

        @asynccontextmanager
        async def session(**kwargs):
            class Client:
                post = staticmethod(fake_request)
                request = staticmethod(fake_request)
            yield Client()

        self.enterContext(patch.object(http.aiohttp, 'ClientSession', session))
        self.enterContext(patch.object(http.aiohttp, 'TCPConnector', return_value=None))

    async def image(self):
        return await http.api(self.cfg,'images/generations',body={'model':'demo','prompt':'never echo me'})

    async def test_safe_fallback_only_before_send_and_one_budget_entry(self):
        self.queue = [refused(), Response(data={'ok':True})]
        calls = []
        token = http.MODEL_METER.set(lambda: calls.append(1))
        try:
            self.assertTrue((await self.image())['ok'])
        finally:
            http.MODEL_METER.reset(token)
        self.assertEqual(calls,[1])
        self.assertEqual([r['proxy'] for r in self.calls],['http://127.0.0.1:17901','http://127.0.0.1:17903'])
        self.assertTrue(all(not r['allow_redirects'] for r in self.calls))

    async def test_moderation_is_specific_private_and_never_retried(self):
        for stage,expected in [('input','输入'),('output','生成结果')]:
            self.calls.clear()
            self.queue=[Response(400, {'error':{'code':'moderation_blocked','type':'invalid_request_error',
                'message':'never echo me','moderation_details':{'moderation_stage':stage,'categories':['violence','untrusted']}}},
                **{'x-request-id':'req_abc123456789'})]
            with self.assertRaises(ValueError) as ctx:
                await self.image()
            self.assertIn(expected,str(ctx.exception))
            self.assertIn('暴力',str(ctx.exception))
            self.assertNotIn('never echo',str(ctx.exception))
            self.assertNotIn('untrusted',str(ctx.exception))
            self.assertIn('req_abc123456789',ctx.exception.evidence)
            self.assertEqual(len(self.calls),1)

    async def test_http_errors_no_replay_no_raw_text(self):
        for status,code,param,message,label in [
            (400,'content_policy_violation',None,'blocked','审核'),
            (400,'invalid_prompt',None,'rejected by our safety system','审核'),
            (400,'invalid_prompt',None,'invalid data','描述'),
            (400,'invalid_value','size','invalid size','尺寸'),
            (400,'invalid_request_error',None,'other','原因'),
            (401,'invalid_api_key',None,'other','密钥'),
            (403,'permission_denied',None,'other','权限'),
            (429,'rate_limit_exceeded',None,'slow down','12 秒'),
            (429,'insufficient_quota',None,'quota','额度'),
            (503,'server_error',None,'unavailable','未自动重试')]:
            self.calls.clear()
            self.queue=[Response(status,{'error':dict(code=code,param=param,message=message+' never echo me')},
                                 **{'Retry-After':'12'})]
            with self.assertRaises(ValueError) as err:
                await self.image()
            self.assertIn(label,str(err.exception))
            self.assertNotIn('never echo',str(err.exception))
            if '审核' not in label:self.assertNotIn('审核',str(err.exception))
            self.assertEqual(1,len(self.calls))

    async def test_body_or_uncertain_failure_never_replayed(self):
        for failure in [asyncio.TimeoutError(), aiohttp.ServerDisconnectedError(),
                        Response(data=asyncio.TimeoutError()),Response(data=refused()),Response(data=b'not json')]:
            self.calls.clear()
            self.queue=[failure]
            with self.assertRaisesRegex(ValueError,'未自动重试'):
                await self.image()
            self.assertEqual(len(self.calls),1)

    async def test_bad_error_body_and_unknown_fields_are_never_logged(self):
        for content in (b'bad-html', b'x' * 40000, {'error':[]},
                        {'error':{'message':'test-credential', 'code':'private', 'param':'private'}},
                        {'error':{'code':'moderation_blocked','moderation_details':{'categories':[None,{}]}}}):
            self.queue=[Response(400,content,**{'x-request-id':'private\nnot-an-id'})]
            with self.assertRaises(ValueError) as err:
                await self.image()
            public=str(err.exception)+err.exception.evidence
            self.assertNotIn('private',public)
            self.assertNotIn('test-credential',public)
            self.assertIn('HTTP 400',public)

    async def test_no_available_alternative_and_recovery(self):
        self.probe.side_effect=lambda p: None
        await self.router.check(full=True)
        self.assertIsNone(await self.router.alternate(self.cfg,self.router.select(self.cfg)))
        self.probe.side_effect=lambda p: 123 if p==17902 else None
        await self.router.check(full=True)
        self.assertEqual('http://127.0.0.1:17902',self.router.select(self.cfg))
        self.assertIsNone(await self.router.alternate(self.cfg,'http://unregistered.invalid'))

    async def test_fresh_edit_body_and_no_second_submission_after_timeout(self):
        from mydesk import agent_media
        self.queue=[refused(),asyncio.TimeoutError()]
        with self.assertRaisesRegex(ValueError,'未自动重试'):
            await agent_media.generate(None,{},(self.cfg,dict(model='example',n=1),b'example','image/png'))
        self.assertEqual(len(self.calls),2)
        a,b=(c['data'] for c in self.calls)
        self.assertIsNot(a,b)
        self.assertEqual(a._fields,b._fields)

    async def test_stream_fallback_before_open_only(self):
        self.queue=[refused(), Response(data=b'data: {"type":"response.completed"}\n')]
        result=[item async for item in stream_model(self.cfg,'openai',{'input':[]},self.router)]
        self.assertEqual(1,len(result))
        self.assertEqual(2,len(self.calls))
        self.calls.clear()
        self.queue=[Response(data=aiohttp.ServerDisconnectedError())]
        with self.assertRaises(ValueError):
            _=[item async for item in stream_model(self.cfg,'openai',{'input':[]},self.router)]
        self.assertEqual(1,len(self.calls))

    async def test_maximum_two_attempts_and_no_unmanaged_failover(self):
        self.queue=[refused(),refused()]
        with self.assertRaisesRegex(ValueError,'未发送'):
            await self.image()
        self.assertEqual(len(self.calls),2)
        for cfg in [dict(self.cfg,proxy=''),dict(self.cfg,base_url='https://example.invalid/v1')]:
            self.calls.clear()
            self.queue=[refused()]
            with self.assertRaises(ValueError):
                await http.api(cfg,'responses',body={})
            self.assertEqual(1,len(self.calls))


class LocalWireTests(unittest.IsolatedAsyncioTestCase):
    """Real aiohttp, but only local loopback endpoints and fictional data."""
    async def asyncSetUp(self):
        self.calls=[]
        self.mode='json'
        async def receiver(reader,writer):
            try:
                headers=await reader.readuntil(b'\r\n\r\n')
                length=next(int(line.split(b':')[1]) for line in headers.splitlines()
                            if line.lower().startswith(b'content-length:'))
                self.calls.append(await reader.readexactly(length))
                if self.mode=='json':
                    writer.write(b'HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}')
                    await writer.drain()
            finally:
                writer.close()
        server=await asyncio.start_server(receiver,'127.0.0.1',0)
        self.addAsyncCleanup(server.wait_closed)
        self.addCleanup(server.close)
        self.url='http://127.0.0.1:'+str(server.sockets[0].getsockname()[1])
        self.cfg=dict(DEFAULTS,base_url='http://example.invalid/v1',api_key='mock')
        from types import SimpleNamespace
        self.route=SimpleNamespace(select=lambda cfg:self.url,alternate=AsyncMock(return_value=self.url))
        token=http.OPENAI_ROUTER.set(self.route)
        self.addCleanup(http.OPENAI_ROUTER.reset,token)

    async def test_connection_refused_reaches_backup_once(self):
        import socket
        with socket.socket() as unused:
            unused.bind(('127.0.0.1',0))
            self.route.select=lambda cfg:'http://127.0.0.1:'+str(unused.getsockname()[1])
            await http.api(self.cfg,'images/generations',body=dict(prompt='test'))
        self.assertEqual(len(self.calls),1)
        self.route.alternate.assert_awaited_once()

    async def test_disconnect_after_upload_is_not_replayed(self):
        self.mode='drop'
        with self.assertRaisesRegex(ValueError,'未自动重试'):
            await http.api(self.cfg,'images/generations',body=dict(prompt='test'))
        self.assertEqual(len(self.calls),1)
        self.route.alternate.assert_not_awaited()
