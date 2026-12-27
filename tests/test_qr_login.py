"""Login contracts use disposable accounts, browsers and databases."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from uuid import uuid4

from aiohttp import CookieJar
from aiohttp.test_utils import TestClient, TestServer
from mydesk.app import create_app, STATE


class QrLoginTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name)
        self.app = create_app(self.path, scheduling=False)
        self.server = TestServer(self.app)
        self.browser = TestClient(self.server, cookie_jar=CookieJar(unsafe=True))
        await self.browser.start_server()
        self.phone = TestClient(self.server, cookie_jar=CookieJar(unsafe=True))
        await self.phone.start_server()
        self.access = json.loads((self.path/'local-access.json').read_text())

    async def asyncTearDown(self):
        await self.phone.close()
        await self.browser.close()
        self.tmp.cleanup()

    async def login_phone(self):
        response = await self.phone.post('/api/login', json={**self.access, 'client':'android'})
        self.assertEqual(response.status, 200)
        self.headers = {'X-MyDesk-CSRF':(await response.json())['csrf']}
        self.token = response.cookies['mydesk_session'].value
        response = await self.phone.post('/api/mobile/devices', headers=self.headers,
            json={'id':'a'*32, 'name':'测试手机', 'local_alarm':True})
        self.assertEqual(response.status, 200)

    async def test_app_session_has_no_time_expiry_and_web_still_expires(self):
        await self.login_phone()
        auth = self.app[STATE]['auth']
        self.assertIsNone(auth.session(self.token)['expires'])
        response = await self.browser.post('/api/login', json=self.access)
        web_token = response.cookies['mydesk_session'].value
        with patch('mydesk.auth.time.time', return_value=4102444800):
            self.assertIsNotNone(auth.session(self.token))
            self.assertIsNone(auth.session(web_token))

    async def test_legacy_app_session_becomes_permanent_when_registering(self):
        response = await self.phone.post('/api/login', json=self.access)
        token = response.cookies['mydesk_session'].value
        headers = {'X-MyDesk-CSRF':(await response.json())['csrf']}
        response = await self.phone.post('/api/mobile/devices', headers=headers,
            json={'id':'b'*32, 'name':'旧版手机'})
        self.assertEqual(response.status, 200)
        self.assertIsNone(self.app[STATE]['auth'].session(token)['expires'])

    async def test_updated_app_promotes_existing_session_on_first_authenticated_sync(self):
        response=await self.phone.post('/api/login',json=self.access)
        token=response.cookies['mydesk_session'].value
        self.assertIsNotNone(self.app[STATE]['auth'].session(token)['expires'])
        response=await self.phone.get('/api/mobile/devices',headers={'X-MyDesk-Client':'android'})
        self.assertEqual(response.status,200)
        self.assertIsNone(self.app[STATE]['auth'].session(token)['expires'])

    async def test_permanent_session_survives_backend_restart(self):
        await self.login_phone()
        from mydesk.auth import Auth
        reopened=Auth(self.path/'auth.sqlite3')
        with patch('mydesk.auth.time.time',return_value=4102444800):
            self.assertIsNotNone(reopened.session(self.token))
            self.assertTrue(reopened.session_active(reopened.session(self.token)['id']))

    async def test_obsolete_qr_endpoints_are_unavailable_even_to_an_authorized_session(self):
        await self.login_phone()
        for sub in ('','/preview','/confirm'):
            response=await self.phone.post('/api/qr-login'+sub,headers=self.headers,json={})
            self.assertEqual(response.status,404)
        self.assertEqual((await self.phone.get('/api/qr-login/'+'a'*32)).status,404)
        self.assertIsNotNone(self.app[STATE]['auth'].session(self.token))

    async def test_logout_and_device_revocation_invalidate_app(self):
        await self.login_phone()
        await self.phone.post('/api/logout', headers=self.headers)
        self.assertIsNone(self.app[STATE]['auth'].session(self.token))
        await self.login_phone()
        response = await self.browser.post('/api/login', json=self.access)
        csrf = (await response.json())['csrf']
        response = await self.browser.delete('/api/mobile/devices/'+'a'*32, headers={'X-MyDesk-CSRF':csrf})
        self.assertEqual(response.status, 200)
        self.assertIsNone(self.app[STATE]['auth'].session(self.token))

    async def test_password_change_revokes_permanent_session(self):
        await self.login_phone()
        response = await self.phone.post('/api/password', headers=self.headers,
            json={'current_password':self.access['password'], 'new_password':uuid4().hex})
        self.assertEqual(response.status, 200)
        self.assertIsNone(self.app[STATE]['auth'].session(self.token))
