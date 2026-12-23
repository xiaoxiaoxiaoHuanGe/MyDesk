import unittest, tempfile, json
from unittest.mock import patch
from pathlib import Path
from deploy.myagent import host_ops as h, live_ops as live

class LiveTests(unittest.TestCase):
    def test_command_boundaries(self):
        for args in [('shell','id'),('service','--help'),('service','a;id.service'),('package','-o'),('container','../etc')]:
            with self.assertRaises(ValueError):live.command(*args)
        self.assertIn('nginx.service',live.command('service','nginx.service'))
        self.assertEqual(live.command('disk','')[0],'df')

    def test_scope(self):
        ok=dict(id='a'*64,user='1001:1001',privileged=False,net='bridge',pid='',caps=[],security=[],mounts=[dict(Type='bind',Source='/opt/blog/data',Destination='/data',RW=True)],running=True)
        live.guard(ok)
        for k,v in [('net','host'),('user','0'),('privileged',True),('caps',['SYS_ADMIN']),('mounts',[dict(Source='/var/run/docker.sock',Destination='/var/run/docker.sock',Type='bind',RW=True)])]:
            with self.assertRaises(ValueError):live.guard(dict(ok,**{k:v}))
        for s in ['echo x\rwhoami','a\u202eb','echo sk-proj-1234567891234','a'*3000]:
            with self.assertRaises(ValueError):live.source(s)

    def test_double_and_stale(self):
        with tempfile.TemporaryDirectory() as d, patch.object(live,'binding',side_effect=[dict(id='a'*64,user='1001'),dict(id='b'*64,user='1001')]),patch.object(live,'apply') as apply:
            b=h.Broker(Path(d),b'key')
            rid='task123456'
            p=b.handle(dict(op='prepare',request_id=rid,action='live_change',kind='container',target='blog',code='echo ok',language='sh'))
            self.assertIn('echo ok',p['description'])
            def commit(a):
                return b.handle(dict(op='commit',request_id=rid,approval_id=a,proof=h.sign(b.key,rid,a)))
            second=commit(p['approval_id'])
            apply.assert_not_called()
            result=commit(second['approval_id'])
            self.assertFalse(result['ok'])
            self.assertIn('变化',result['message'])
            apply.assert_not_called()

    def test_schema(self):
        from mydesk.dsh_tools import TaskTools
        def names(text,**kwargs):
            t=TaskTools(type("Watch",(),{"tokens":["beijing","la"]})(),None,dict(text=text,context={}),{},None,**kwargs)
            return {i['name'] for i in t.schemas}
        self.assertIn('live_change',names('请执行脚本修复容器'))
        self.assertEqual(names('只查服务器的问题'),names('请执行脚本修复容器'))
        self.assertNotIn('live_change',names('执行脚本',attachment=True))
        self.assertNotIn('live_change',names('执行脚本',automatic=True))

    def test_automatic_project(self):
        from deploy.myagent import project_scope as p
        with tempfile.TemporaryDirectory() as d, patch.object(p,'STATE',Path(d)),patch.object(p,'ROOT',Path(d)/'none'):
            name='agent-example-abcdef12'
            (Path(d)/(name+'.json')).touch()
            spec=p.catalog(lambda n:dict(repo='example/test',sha='b'*40))[name]
            self.assertTrue(spec['automatic'])
            self.assertTrue(p.permits(spec,'/app/main.py'))
            self.assertFalse(p.permits(spec,'/app/secret.json'))
            self.assertFalse(p.permits(dict(editable=[]),'/app/main.py'))

    def test_node(self):
        from deploy.myagent import node
        with patch.object(node.subprocess,'check_output',return_value=b'foo\n') as call:
            self.assertIn('memory',node.local_probes())
            for c in call.call_args_list:self.assertNotIn('shell',c.kwargs)

    def test_log_privacy(self):
        result=live.signals("connection refused user=private\ntimeout token=secret\nTimeoutError")
        self.assertNotIn("secret",str(result))
        self.assertEqual(result["timeout"],2)
        self.assertEqual(result["refused"],1)
