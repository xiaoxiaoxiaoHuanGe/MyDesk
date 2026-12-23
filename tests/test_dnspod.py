import copy,os,unittest,tempfile
from pathlib import Path
from unittest.mock import patch,Mock,AsyncMock
from uuid import uuid4

ZONE='example.com'
NS=['a.dnspod.net','b.dnspod.net']

class Memory:
    def __init__(self):
        self.records=[]
        self.calls=[]
        self.seq=1000
    def __call__(self,action,**kw):
        self.calls.append(action)
        if action=='DescribeDomainList':
            return dict(DomainList=[dict(Name=ZONE,DomainId=1)],DomainCountInfo={'DomainTotal':1})
        if action=='DescribeDomain':
            return dict(DomainInfo={'DomainId':1,'Domain':ZONE,'DnspodNsList':NS,'TTL':60})
        if action=='DescribeRecordList':
            return dict(RecordCountInfo={'TotalCount':len(self.records)},RecordList=copy.deepcopy(self.records[kw['Offset']:kw['Offset']+2]))
        if action=='CreateRecord':
            self.seq+=1
            row={'RecordId':self.seq}
            self.records.append(row)
        else:row=next(r for r in self.records if r['RecordId']==kw['RecordId'])
        if action=='DeleteRecord':self.records.remove(row)
        else:row.update(Name=kw['SubDomain'],Type=kw['RecordType'],Value=kw['Value'],Line=kw['RecordLine'],
                        Status=kw.get('Status','ENABLE'),TTL=kw['TTL'],MX=kw.get('MX',0))
        return dict(RecordId=row['RecordId'],RequestId='demo')

class DNS(unittest.TestCase):
    def setUp(self):
        from deploy.myagent import dns_provider as dns
        self.dns=dns
        self.api=Memory()
        self.d=dns.Provider(self.api,[ZONE])
        self.ns=self.enterContext(patch.object(dns,'delegation',return_value=NS))
        self.enterContext(patch.object(dns,'check_live',return_value=dict(verified=True,detail='权威已生效')))
        self.base=dict(zone=ZONE,host='api',type='A',value='192.0.2.1',ttl=600)
    def create(self,**overrides):
        p=self.d.prepare(dict(self.base,**overrides,action='create'))
        return self.d.apply(p)
    def test_end_to_end(self):
        self.assertEqual(len(self.d.zones()),1)
        self.create()
        with self.assertRaises(ValueError):self.create()
        with self.assertRaises(ValueError):self.create(type='CNAME',value='site.example.net')
        entry=self.d.prepare(dict(action='modify',zone=ZONE,id=1001,host='web',type='AAAA',value='2001:db8::1',ttl=900))
        self.d.apply(entry)
        self.assertEqual(self.api.records[0]['TTL'],900)
        drop=self.d.prepare(dict(action='delete',zone=ZONE,id=1001))
        self.assertIn('web.example.com',drop['description'])
        self.assertIn('2001:db8::1',drop['description'])
        self.api.records[0]['TTL']=800
        with self.assertRaises(ValueError):self.d.apply(drop)
        self.d.apply(self.d.prepare(dict(action='delete',zone=ZONE,id=1001)))
        self.assertEqual(self.api.records,[])
    def test_impacts_and_pages(self):
        self.create(type='TXT',value='one')
        self.create(host='blog',type='CNAME',value='target.example.net')
        self.create(host='mail',type='MX',mx=10,value='mail.example.net')
        self.assertEqual(len(self.d.rows(ZONE)),3)
        p=self.d.prepare(dict(action='modify',zone=ZONE,id=1003,mx=20))
        self.assertTrue(p['sensitive'])
        self.assertIn('20',p['description'])
        with self.assertRaises(ValueError):self.create(host='x',type='MX',value='mail.example.net')
        with self.assertRaises(ValueError):self.create(host='outside.bad.net')
        with self.assertRaises(ValueError):self.create(host='a',ttl=0)
        with self.assertRaises(ValueError):self.create(host='a',value='garbage')
    def test_wrong_ns(self):
        self.ns.return_value=['ns.other.invalid']
        with self.assertRaisesRegex(ValueError,'委派'):self.create()
        self.assertNotIn('CreateRecord',self.api.calls)
    def test_root_key_rejected(self):
        for who in ({'Type':'RootAccount','UserId':'1','AccountId':'1'},{'Type':'CAMUser','UserId':'1','AccountId':'1'},{}):
            with self.assertRaises(ValueError):self.dns.check_identity(who)
        self.dns.check_identity({'Type':'CAMUser','UserId':'2','AccountId':'1','PrincipalId':'2'})
    def test_drift_after_preview(self):
        p=self.d.prepare(dict(self.base,action='create'))
        self.create(value='192.0.2.3')
        with self.assertRaises(ValueError):self.d.apply(p)
        self.assertEqual(self.api.calls.count('CreateRecord'),1)
    def test_missing_auth(self):
        with patch.dict(os.environ,{},clear=True),self.assertRaisesRegex(ValueError,'CAM'):
            self.dns.Provider().zones()
    def test_double_confirmation(self):
        from deploy.myagent import host_ops as o
        secret=b'x'*32
        with tempfile.TemporaryDirectory() as path,patch.object(o,'plan',return_value={'sensitive':True,'description':'修改 MX'}),patch.object(o,'execute',return_value='完成') as execute:
            b=o.Broker(Path(path),secret)
            rid=uuid4().hex
            a=b.handle(dict(op='prepare',request_id=rid,action='dns'))
            def commit(aid):
                return b.handle(dict(op='commit',request_id=rid,approval_id=aid,proof=o.sign(secret,rid,aid)))
            two=commit(a['approval_id'])
            self.assertNotEqual(two['approval_id'],a['approval_id'])
            execute.assert_not_called()
            with self.assertRaises(ValueError):commit(a['approval_id'])
            commit(two['approval_id'])
            commit(two['approval_id'])
            execute.assert_called_once()
