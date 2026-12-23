import unittest,tempfile,os
from unittest.mock import patch,Mock
from pathlib import Path
from mydesk.operations import intent

class Site(unittest.TestCase):
    def test_auto(self):
        self.assertTrue(intent('帮我部署 https://github.com/example/Foo_Bar')['auto_domain'])
        self.assertFalse(intent('只在本机部署 https://github.com/example/repo')['auto_domain'])
        self.assertEqual(intent('部署 https://github.com/example/repo 到 https://api.example.com')['domain'],'api.example.com')
    def test_dry_preview(self):
        from deploy.myagent import dns_site as s
        self.assertEqual(s.propose('user/Foo_Bar','example.com'),'foo-bar.example.com')
        with tempfile.TemporaryDirectory() as tmp,patch.object(s,'VHOST',Path(tmp)),patch.dict(os.environ,MYAGENT_PUBLIC_IPV4='192.0.2.1'):
            p=Mock(allowed={'example.com'})
            p.info.return_value={'TTL':600}
            p.verified_ns.return_value=['ns1','ns2']
            p.rows.return_value=[]
            p.prepare.return_value={'op':'create','new':{'Name':'api','TTL':600}}
            site=s.preview('api.example.com',p)
            self.assertEqual(site['ip'],'192.0.2.1')
            p.apply.assert_not_called()
            for typ in ('AAAA','CNAME','A','NS'):
                p.rows.return_value=[dict(Name='api',Type=typ,Value='192.0.2.2')]
                with self.assertRaises(ValueError):s.preview('api.example.com',p)
    def test_certificate_failure_only_reverts_new_record(self):
        from deploy.myagent import dns_site as s
        with tempfile.TemporaryDirectory() as tmp,patch.object(s,'VHOST',Path(tmp)),patch.object(s,'TLS',Path(tmp)/'ssl'):
            p=Mock()
            p.verified_ns.return_value=['ns1','ns2']
            p.apply.return_value={'id':7,'confirmed':True}
            p.rows.side_effect=[[],[dict(Name='api',RecordId=7,Type='A',Line='默认',Value='192.0.2.1',TTL=600,Status='ENABLE')]]
            p.prepare.return_value={'op':'delete','old':dict(Name='api',RecordId=7,Type='A',Line='默认',Value='192.0.2.1',TTL=600,Status='ENABLE')}
            site=dict(domain='api.example.com',zone='example.com',ip='192.0.2.1',change=dict(op='create',new=dict(Name='api',TTL=600)))
            with patch.object(s,'await_dns'),patch.object(s,'reload_web'),patch.object(s,'issue',side_effect=ValueError('certificate')):
                with self.assertRaises(ValueError):s.publish(site,3456,Path(tmp)/'demo.conf',p)
            self.assertEqual(p.apply.call_count,2)
            self.assertFalse((Path(tmp)/'demo.conf').exists())
