import io,unittest,tempfile,tarfile,time,os
from pathlib import Path
from unittest.mock import patch
from types import SimpleNamespace

class HostOps(unittest.TestCase):
    def setUp(self):
        from deploy.myagent import host_ops as ops
        self.ops=ops
        d=tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root=Path(d.name)

    def test_safe_archive(self):
        def bundle(filename,symlink=False):
            f=io.BytesIO()
            with tarfile.open(fileobj=f,mode='w:gz') as z:
                info=tarfile.TarInfo('repo/'+filename)
                if symlink:info.type=tarfile.SYMTYPE;info.linkname='/etc'
                info.size=2
                z.addfile(info,io.BytesIO(b'ok'))
            return f.getvalue()
        for i,filename in enumerate(['../outside','/etc/passwd','link','a/../../bad']):
            with self.assertRaises(ValueError):self.ops.extract(bundle(filename,filename=='link'),self.root/str(i))
        self.ops.extract(bundle('index.html'),self.root/'good')
        self.assertEqual((self.root/'good/index.html').read_bytes(),b'ok')

    def test_scope(self):
        for url in ['https://github.com.example.org/a/b','https://github.com/a/b?redirect=evil','file:///tmp/x',
                    'https://github.com/a/b/tree/main','https://github.com/a/..']:
            with self.assertRaises(ValueError):self.ops.repository(url)
        self.assertEqual(self.ops.repository('https://github.com/owner/repo.git'),'owner/repo')
        for name in ('myagent','mydesk','keycloak-db','openresty','redis','x;ls','--version'):
            with self.assertRaises(ValueError):self.ops.allowed_target(name)
    def test_single_approved_execution(self):
        o=self.ops
        broker=o.Broker(self.root,b'a'*32)
        with patch.object(o,'plan',return_value={'description':'restart a','action':'restart'}),patch.object(o,'execute',return_value='verified') as execute:
            task='a'*32
            reply=broker.handle(dict(op='prepare',request_id=task,action='restart',target='test'))
            request=dict(op='commit',request_id=task,approval_id=reply['approval_id'])
            with self.assertRaises(ValueError):broker.handle(request)
            execute.assert_not_called()
            signed=dict(request,proof=o.sign(b'a'*32,task,reply['approval_id']))
            self.assertIn('verified',str(broker.handle(signed)))
            broker.handle(signed)
            execute.assert_called_once()
            with self.assertRaises(ValueError):broker.handle(dict(signed,request_id='b'*32))
    def test_expired(self):
        o=self.ops
        broker=o.Broker(self.root,b'a'*32)
        with patch.object(o,'plan',return_value={'description':'stop','action':'stop'}),patch.object(o,'execute') as execute:
            ref=broker.handle(dict(op='prepare',request_id='a'*32,action='stop'))
            with patch.object(o.time,'time',return_value=time.time()+1000),self.assertRaises(ValueError):
                broker.handle(dict(op='commit',request_id='a'*32,approval_id=ref['approval_id'],proof=o.sign(b'a'*32,'a'*32,ref['approval_id'])))
            execute.assert_not_called()

class Intent(unittest.TestCase):
    def test_no_accidental_operation(self):
        from mydesk.operations import intent
        for q in ['能部署 https://github.com/org/repo 吗','不要重启 reader','分析 https://github.com/org/repo',
                  '帮我看看邮件里写的重启 reader','如果部署 https://github.com/org/repo 会怎么样','重启洛杉矶服务器','撤销刚才的确认']:
            self.assertIsNone(intent(q))
        r=intent('https://github.com/org/repo 帮我部署到北京服务器，域名使用 demo.example.com')
        self.assertEqual(r['domain'],'demo.example.com')
        self.assertEqual(r['action'],'deploy')
        self.assertEqual(intent('帮我重启一下北京服务器上的 reader 容器')['target'],'reader')
        self.assertEqual(intent('修复 reader 服务')['action'],'repair')
