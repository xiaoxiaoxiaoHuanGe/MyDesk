import tempfile,unittest
from pathlib import Path
from unittest.mock import patch
from deploy.myagent import dsh_worker as worker, repair_la as la

class HostRuntime(unittest.TestCase):
    def test_reuse(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=worker.workspace(Path(tmp),'a'*32)
            (p/'test').write_text('hello')
            self.assertEqual((worker.workspace(Path(tmp),'a'*32)/'test').read_text(),'hello')
            self.assertNotEqual(worker.workspace(Path(tmp),'b'*32),p)
            for bad in ['../','',None,'web/task']:
                with self.assertRaises(ValueError):worker.workspace(Path(tmp),bad)

    def test_approval_bound(self):
        t=dict(id='a'*32,until=1000,boot='b'*36,unit='demo.service',stamp='145',op='restart')
        for change in [dict(unit='other.service'),dict(stamp='146')]:
            self.assertNotEqual(la.canonical(t),la.canonical(dict(t,**change)))
        for name in ['sshd.service','kdump.service','myagent-node.service','/opt/demo.service','a.service;id','systemd-journald.service']:
            self.assertFalse(la.eligible_unit(name))
        self.assertTrue(la.eligible_unit('demo.service'))

    def test_drift(self):
        t=dict(id='a'*32,until=1000,boot='b'*36,unit='demo.service',stamp='145',op='restart')
        with patch.object(la,'unit_state',return_value=dict(state='failed',stamp='146')),patch.object(la.subprocess,'check_call') as run:
            self.assertFalse(la.retry(t))
            run.assert_not_called()

    def test_failed_unit_one_retry(self):
        t=dict(id='a'*32,until=1000,boot='b'*36,unit='demo.service',stamp='145',op='restart')
        old=dict(state='failed',stamp='145',local=True)
        new=dict(state='active',stamp='146',result='success')
        with patch.object(la,'unit_state',side_effect=[old,new]),patch.object(la.time,'time',return_value=900),patch.object(la.time,'sleep'),patch.object(la.subprocess,'check_call') as run:
            self.assertTrue(la.retry(t))
            run.assert_called_once_with(['/usr/bin/timeout','30','/usr/bin/systemctl','restart','demo.service'])

    def test_no_restart_on_expiry(self):
        t=dict(id='a'*32,until=1000,boot='b'*36,unit='demo.service',stamp='145',op='restart')
        with patch.object(la,'unit_state',return_value=dict(state='failed',stamp='145',local=True)),patch.object(la.time,'time',return_value=1000),patch.object(la.subprocess,'check_call') as run:
            self.assertFalse(la.retry(t))
            run.assert_not_called()

    def test_observe_mode_blocks_restart_but_not_read(self):
        from mydesk.repairs import heartbeat
        from unittest.mock import Mock
        from pathlib import Path
        w=Mock(cfg={'paused':False},path=Path('.'))
        w.now.return_value=500
        ticket=dict(id='a'*32,until=1000,boot='b'*36,unit='demo.service',stamp='145',op='restart')
        w.get.side_effect=lambda k:ticket if k=='la_ticket' else 'observe'
        data=dict(kdump=dict(boot=ticket['boot']))
        response={}
        heartbeat(w,data,response)
        self.assertNotIn('repair_ticket',response)
        ticket['op']='inspect'
        heartbeat(w,data,response)
        self.assertEqual(response['repair_ticket'],ticket)
