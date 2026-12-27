import asyncio
import copy,os,unittest,tempfile
import sqlite3
from contextlib import closing
from datetime import datetime
from pathlib import Path
from types import SimpleNamespace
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
    def test_missing_records_requires_complete_consistent_pages(self):
        pages = [dict(RecordCountInfo={'TotalCount': 2}, RecordList=[dict(RecordId=1002)]),
                 dict(RecordCountInfo={'TotalCount': 1}, RecordList=[])]
        with patch.object(self.d, 'api', side_effect=pages):
            self.assertEqual(self.d.missing_records({ZONE: [1001]}), {})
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


class DNSNotifications(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from deploy.myagent import dns_provider, host_ops
        from mydesk.steward_server import Service

        path = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.service = Service(path, path, {}, 'mydesk')
        self.addAsyncCleanup(self.service.close)
        self.clock = datetime(2026, 1, 1, 23, tzinfo=self.service.w.zone).timestamp()
        self.service.w.clock = lambda: self.clock
        self.service.w.manage(dict(op='settings', brief=False))
        self.service.desk.call = AsyncMock(side_effect=lambda op, **_: [] if op == 'tasks' else {})

        self.zones = {ZONE: Memory(), 'example.net': Memory()}
        self.provider = dns_provider.Provider(lambda op, **kw: self.zones[kw['Domain']](op, **kw), self.zones)
        self.enterContext(patch.object(dns_provider, 'delegation', return_value=NS))
        self.live = self.enterContext(patch.object(dns_provider, 'check_live', return_value=dict(
            verified=False, detail='权威已更新，递归缓存待刷新')))
        self.enterContext(patch.object(host_ops, 'Provider', return_value=self.provider))
        self.broker = host_ops.Broker(path, b'x'*32)
        self.rpc = self.enterContext(patch('mydesk.operations.rpc', new=AsyncMock(
            side_effect=lambda fields, _: self.broker.handle(fields))))

    async def change(self, action, **fields):
        from deploy.myagent.host_ops import sign
        from mydesk.operations import perform

        job = SimpleNamespace(data=dict(request_id=uuid4().hex), signal=asyncio.Event(), update=Mock())

        def approve(job):
            job.proof = sign(self.broker.key, job.data['request_id'], job.data['approval_id'])
            job.answer = True
            job.signal.set()

        engine = SimpleNamespace(watch=self.service.w, persist=approve)
        return await perform(engine, job, dict(action='dns', change=dict(fields, action=action)))

    async def messages(self):
        await self.service.tick()
        return self.service.desk.call.await_args.kwargs['messages']

    async def test_confirmed_delete_clears_only_its_pending_notice_at_quiet_end(self):
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.2')
        await self.change('create', zone='example.net', host='api', type='A', value='192.0.2.1')
        self.assertEqual(await self.messages(), [])

        self.clock += 3600
        await self.change('delete', zone='EXAMPLE.COM.', id=1001)
        self.assertEqual([row['RecordId'] for row in self.zones[ZONE].records], [1002])
        self.assertEqual(await self.messages(), [])
        self.clock += 8*3600
        messages = await self.messages()
        self.assertEqual(len(messages), 3)
        self.assertTrue(any('DNSPod · 删除' in row['detail'] for row in messages))
        self.assertTrue(any('api.example.net' in row['detail'] for row in messages))
        self.assertTrue(any('192.0.2.2' in row['detail'] for row in messages))
        self.assertFalse(any('新记录  api.example.com  A  "192.0.2.1"' in row['detail'] for row in messages))
        self.assertTrue(any('新记录  api.example.com  A  "192.0.2.1"' in row['detail']
                            for row in self.service.w.events()))
        self.assertEqual(await self.messages(), [])

    async def test_failed_or_unconfirmed_delete_keeps_pending_notice(self):
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        with patch.object(self.provider, 'apply', side_effect=ValueError('删除失败')):
            await self.change('delete', zone=ZONE, id=1001)
        with patch.object(self.provider, 'apply', return_value=dict(
                zone=ZONE, id=1001, confirmed=False, verified=False, detail='API 已受理，回读待核实')):
            await self.change('delete', zone=ZONE, id=1001)
        self.clock += 9*3600
        messages = await self.messages()
        self.assertCountEqual([row['status'] for row in messages], ['等待传播', '需核实', '等待传播'])
        self.assertTrue(any('DNSPod · 新增' in row['detail'] for row in messages))

    async def test_external_delete_clears_queued_creation_at_quiet_end(self):
        self.clock = datetime(2026, 1, 1, 23, 22, 55, tzinfo=self.service.w.zone).timestamp()
        await self.change('create', zone=ZONE, host='removed', type='A', value='192.0.2.1')
        await self.change('create', zone=ZONE, host='still-here', type='A', value='192.0.2.2')
        self.zones[ZONE]('DeleteRecord', Domain=ZONE, RecordId=1001)
        self.rpc.reset_mock()
        self.assertEqual(await self.messages(), [])
        self.rpc.assert_not_awaited()

        self.clock = datetime(2026, 1, 2, 8, 0, 21, tzinfo=self.service.w.zone).timestamp()
        messages = await self.messages()
        self.assertEqual(len(messages), 1)
        self.assertIn('still-here.example.com', messages[0]['detail'])
        self.rpc.assert_awaited_once()
        request = self.rpc.await_args.args[0]
        self.assertEqual(request['op'], 'dns_read')
        self.assertCountEqual(request['query']['targets'].values(), [dict(zone=ZONE, id=1001), dict(zone=ZONE, id=1002)])
        self.assertTrue(any('removed.example.com' in row['detail'] for row in self.service.w.events()))
        self.assertEqual(await self.messages(), [])

    async def test_unavailable_dns_read_does_not_drop_waiting_or_unrelated_alerts(self):
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        self.zones[ZONE]('DeleteRecord', Domain=ZONE, RecordId=1001)
        self.service.w.event('service:demo', '测试告警', '需查看', '异常', notify=True)
        self.rpc.side_effect = ValueError('模拟运维桥读取超时')
        self.clock += 9*3600
        messages = await self.messages()
        self.assertCountEqual([row['status'] for row in messages], ['需核实', '异常'])
        alert = next(row for row in messages if row['status'] == '需核实')
        self.assertIn('当前 DNSPod 记录状态未能核实', alert['detail'])
        self.assertIn('记录 ID 1001', alert['detail'])
        self.assertNotIn('权威已更新，递归缓存待刷新', alert['detail'])
        self.assertEqual(await self.messages(), [])

    async def test_legacy_queue_uses_its_original_approval_to_check_record_identity(self):
        watch = self.service.w
        for host in ('removed', 'still-here'):
            await self.change('create', zone=ZONE, host=host, type='A', value='192.0.2.1')
            aid = self.rpc.await_args.args[0]['approval_id']
            if host == 'removed':removed_approval = aid
            watch.db.execute("UPDATE events SET action='{}' WHERE subject=?", ('ops:'+aid,))
            with closing(sqlite3.connect(self.broker.path/'plans.sqlite3')) as db, db:
                db.execute("UPDATE plans SET body=json_remove(body,'$.dns_result') WHERE id=?", (aid,))
        self.zones[ZONE]('DeleteRecord', Domain=ZONE, RecordId=1001)

        # An older event copied without its approval must not inherit another event's proof.
        removed = next(row for row in watch.events() if 'removed.example.com' in row['detail'])
        watch.event('ops:'+uuid4().hex, removed['title'], removed['detail'], '等待传播', notify=True)
        present = next(row for row in watch.events() if 'still-here.example.com' in row['detail'])
        watch.event('ops:'+removed_approval, present['title'], present['detail'], '等待传播', notify=True)
        self.clock += 9*3600
        messages = await self.messages()
        self.assertCountEqual([row['status'] for row in messages], ['等待传播', '需核实', '需核实'])
        self.assertTrue(any(row['status'] == '等待传播' and 'still-here.example.com' in row['detail'] for row in messages))
        self.assertTrue(any(row['status'] == '需核实' and 'removed.example.com' in row['detail'] for row in messages))
        self.assertTrue(any(row['status'] == '需核实' and 'still-here.example.com' in row['detail'] for row in messages))

    async def test_unconfirmed_creation_is_not_treated_as_deleted_when_absent(self):
        with patch.object(self.provider, 'apply', return_value=dict(
                zone=ZONE, id=1001, confirmed=False, verified=False, detail='API 已受理，回读待核实')):
            await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        self.rpc.reset_mock()
        self.clock += 9*3600
        self.assertEqual([row['status'] for row in await self.messages()], ['需核实'])
        self.rpc.assert_not_awaited()

    async def test_local_delete_during_recheck_keeps_old_creation_out_of_sync(self):
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        relay = self.rpc.side_effect

        async def recheck(fields, timeout):
            if fields['op'] != 'dns_read':
                return relay(fields, timeout)
            snapshot = relay(fields, timeout)
            await self.change('delete', zone=ZONE, id=1001)
            return snapshot

        self.rpc.side_effect = recheck
        self.clock += 9*3600
        self.assertEqual(await self.messages(), [])
        messages = await self.messages()
        self.assertEqual(len(messages), 1)
        self.assertIn('DNSPod · 删除', messages[0]['detail'])

    async def test_verified_modify_clears_old_pending_notice_and_commit_replays_receipt(self):
        await self.change('create', zone=ZONE, host='api', type='A', value='192.0.2.1')
        self.live.return_value = dict(verified=True, detail='权威与本机递归解析均符合预期')
        self.clock += 60
        await self.change('modify', zone=ZONE, id=1001, value='192.0.2.2')
        commit = self.rpc.await_args.args[0]
        self.assertEqual(self.broker.handle(commit)['dns'], dict(zone=ZONE, id=1001, confirmed=True))
        self.assertEqual(self.zones[ZONE].calls.count('ModifyRecord'), 1)
        self.clock += 9*3600
        self.assertEqual(await self.messages(), [])
