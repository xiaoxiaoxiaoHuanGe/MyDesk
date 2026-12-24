from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from deploy.myagent import host_ops,host_script


class Programs(unittest.TestCase):
    def setUp(self):
        self.fields=dict(action='host_script',goal='read uptime',risk='none',rollback='none',code='uptime')

    def test_no_replay_or_substitution(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(host_script,'execute',return_value='退出码 0\nok') as run:
            broker=host_ops.Broker(Path(tmp),b'test')
            task='program-test'
            plan=broker.handle(dict(self.fields,op='prepare',request_id=task))
            aid=plan['approval_id']
            self.assertEqual(plan['description'],'目标：read uptime\n影响：none')
            with self.assertRaises(ValueError):
                broker.handle(dict(self.fields,op='prepare',request_id=task,slot=1))
            with self.assertRaises(ValueError):
                broker.handle(dict(self.fields,op='prepare',request_id=task,slot=1,phase='inspect',code='date'))
            data=dict(op='commit',request_id=task,approval_id=aid,code='echo other')
            with self.assertRaises(ValueError):broker.handle(data)
            run.assert_not_called()
            data['proof']=host_ops.sign(b'test',task,aid)
            broker.handle(data)
            broker.handle(data)
            run.assert_called_once()
            self.assertEqual(run.call_args.args[0]['code'],'uptime')

    def test_invalid_programs(self):
        for code in ['echo \u202ehidden','x\r','x'*6001,'','echo github_pat_example']:
            with self.assertRaises(ValueError):host_script.prepare(dict(self.fields,code=code))
        p=host_script.prepare(self.fields)
        p['code']='different'
        with self.assertRaises(ValueError):host_script.execute(p,'test')

    def test_work_file_is_frozen(self):
        from unittest.mock import Mock
        data=dict(self.fields,workspace='a'*32,file='release.sh')
        data.pop('code')
        with patch.object(host_script,'snapshot',Mock(side_effect=['echo first','echo changed'])) as read:
            p=host_script.prepare(data)
            self.assertNotIn('echo first',p['description'])
            self.assertEqual('echo first',p['code'])
            read.assert_called_once_with('a'*32,'release.sh')
        for ws,file in [('a'*32,'../other.sh'),('a'*32,'/etc/passwd'),('..','test')]:
            with self.assertRaises(ValueError):host_script.snapshot(ws,file)
