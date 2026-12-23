"""Exercise the real SDK request builder without sending any credentials."""
import json
import os
import unittest
from unittest.mock import patch
from deploy.myagent import dns_provider as dns


class IdentityTests(unittest.TestCase):
    def test_sts_diagnosis(self):
        class Missing(Exception):
            code='MissingParameter'
        class Client:
            def GetCallerIdentity(self,request):
                raise Missing("do-not-print")
        class Models:
            class GetCallerIdentityRequest:
                def from_json_string(self,_):pass
        with self.assertRaises(ValueError) as raised:
            dns.Tencent.__new__(dns.Tencent).call(Client(),Models,'GetCallerIdentity',{})
        self.assertIn('地域',str(raised.exception))
        self.assertNotIn('记录冲突',str(raised.exception))
        self.assertNotIn('do-not-print',str(raised.exception))

    def test_sdk_identity_request(self):
        try:
            from requests import Response
            import tencentcloud
        except ImportError:
            self.skipTest('Run with the isolated host SDK')
        observed=[]
        def send(session,request,**opts):
            action=request.headers['X-TC-Action']
            observed.append((action,request.headers.get('X-TC-Region')))
            if action=='GetCallerIdentity':
                data=dict(UserId='123456',PrincipalId='123456',AccountId='987654',Type='CAMUser')
            else:
                data=dict(DomainList=[dict(Name='example.com',DomainId=7)],DomainCountInfo=dict(DomainTotal=1))
            r=Response()
            r.status_code=200
            r.headers['Content-Type']='application/json'
            r._content=json.dumps(dict(Response=dict(data,RequestId='fixture'))).encode()
            return r
        with patch.dict(os.environ,dict(TENCENTCLOUD_SECRET_ID='fake-only',TENCENTCLOUD_SECRET_KEY='fake-only',
                                      MYAGENT_CAM_UIN='123456'),clear=True),patch('requests.Session.send',send):
            self.assertEqual(dns.Provider(zones=['example.com']).zones()[0]['id'],7)
        self.assertEqual(observed[0],('GetCallerIdentity','ap-beijing'))
        self.assertEqual(observed[1][0],'DescribeDomainList')
