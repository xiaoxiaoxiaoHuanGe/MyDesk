import tempfile
import unittest
from pathlib import Path
from mydesk.steward import Watch
from deploy.myagent import maintenance as cleanup

class DiskTests(unittest.TestCase):
    def test_reclaimed_space_is_increase_in_available_bytes(self):
        self.assertEqual(cleanup.reclaimed(10,30),20)
        self.assertEqual(cleanup.reclaimed(30,10),0)

    def test_thresholds(self):
        self.assertEqual(cleanup.plan(60,False,False),[])
        self.assertEqual(cleanup.plan(75,False,False),['analyze'])
        self.assertEqual(cleanup.plan(85,False,False),['analyze','alert'])
        self.assertIn('cache',cleanup.plan(90,False,False))
        self.assertNotIn('backup',cleanup.plan(90,False,False))
        self.assertEqual(len(set(cleanup.plan(95,True,True))),len(cleanup.plan(95,True,True)))

    def test_never_prune_active(self):
        self.assertEqual(cleanup.expired([4,1,5,3,2],1),[2])
        self.assertFalse(cleanup.expired([4,1,5,3,2],6))

    @unittest.skipUnless(__import__('os').name=='posix','Linux flock')
    def test_real_retention_and_lock(self):
        import os,json,hashlib
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as tmp, __import__('contextlib').chdir(tmp):
            Path('.release-publish.lock').touch(mode=0o444)
            files=Path('artifacts')
            files.mkdir()
            for code in range(5):
                data=str(code).encode()
                key=hashlib.sha256(data).hexdigest()
                meta=json.dumps(dict(artifact_id=key,version_code=code,channel='release',
                    certificate_sha256='fixture',package_name='app.mydesk.android'))
                (files/(key+'.json')).write_text(meta)
                (files/(key+'.apk')).write_bytes(data)
                if code==0:Path('release.json').write_text(meta)
            with patch.object(cleanup,'authorized',return_value=True):
                cleanup.packages()
            self.assertEqual(sorted(int(p.read_bytes()) for p in files.glob('*.apk')),[0,2,3,4])

    def test_pause_and_revoke(self):
        with tempfile.TemporaryDirectory() as d:
            base=Path(d)
            w=Watch(base,{'beijing':'abc','la':'def'})
            try:
                (base/'maintenance.installed').touch()
                w.maintenance()
                self.assertFalse((base/'maintenance.enabled').exists())
                w.manage(dict(op='policy',id='cleanup.beijing',enabled=True))
                self.assertTrue((base/'maintenance.enabled').exists())
                w.manage(dict(op='settings',paused=True))
                self.assertFalse((base/'maintenance.enabled').exists())
                w.manage(dict(op='settings',paused=False))
                w.manage(dict(op='policy',id='cleanup.beijing',enabled=False))
                self.assertFalse((base/'maintenance.enabled').exists())
            finally:w.db.close()
