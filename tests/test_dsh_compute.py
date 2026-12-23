import unittest
import os

class SandboxTests(unittest.TestCase):
    def test_isolated_user_and_no_network(self):
        from pathlib import Path
        spec=(Path(__file__).resolve().parents[1]/'deploy/myagent/dsh.compose.yaml').read_text().split('  compute:')[1]
        for key in ('network_mode: none','cap_drop: [ALL]','pids_limit:','no-new-privileges','read_only: true'):
            self.assertIn(key,spec)
        self.assertNotIn('/agent:',spec)
        self.assertNotIn('/bridge:',spec)
        self.assertNotIn('docker.sock',spec)

    @unittest.skipUnless(os.environ.get('MYDESK_COMPUTE_TEST')=='isolated','Linux isolated runtime')
    def test_evaluation_and_bounds(self):
        from deploy.myagent.compute import run
        self.assertIn('21',run('print(sum(range(7)))')['output'])
        self.assertNotEqual(run('import os; print(os.listdir("/compute"))')['exit'],0)
        self.assertNotIn('private-env',run('import os;print(os.environ)')['output'])
        self.assertLessEqual(len(run('print("x"*50000)')['output']),8000)
        self.assertNotEqual(run('import os; os.fork()')['exit'],0)
