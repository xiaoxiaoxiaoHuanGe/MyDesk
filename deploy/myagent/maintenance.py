"""Fixed host maintenance jobs. Policy only grants or revokes a bounded list."""
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import time

HOME=Path('/opt/myagent')
DESK=Path('/opt/mydesk')
WORK=HOME/'maintenance'
RESULT=HOME/'maintenance-report'/'status.json'

def plan(percent,daily,weekly):
    jobs=[]
    if percent>=75:jobs.append('analyze')
    if percent>=85:jobs.append('alert')
    if daily:jobs+=['rotate','journal','backup','packages']
    if weekly or percent>=90:jobs.append('cache')
    return jobs

def expired(codes,active):
    if active not in codes:return []
    return sorted(set(codes)-set(sorted(codes,reverse=True)[:3])-{active})

def authorized():
    permit=HOME/'state/maintenance.enabled'
    try:
        s=permit.lstat()
        return (stat.S_ISREG(s.st_mode) and s.st_uid==10001 and 0<=time.time()-s.st_mtime<150
                and not (HOME/'state/PAUSE').exists() and (os.getuid()!=0 or not (WORK/'STOP').exists()))
    except OSError:return False

def packages():
    import fcntl
    root=Path('.')
    folder=root/'artifacts'
    if folder.is_symlink():raise ValueError('link')
    with (root/'.release-publish.lock').open('rb') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        current=json.loads((root/'release.json').read_bytes())
        found={}
        for p in folder.glob('*.json'):
            if not re.fullmatch('[a-f0-9]{64}',p.stem) or p.is_symlink():continue
            d=json.loads(p.read_bytes())
            if d.get('channel')!='release' or d.get('package_name')!='app.mydesk.android':continue
            if d['certificate_sha256']!=current['certificate_sha256']:continue
            apk=p.with_suffix('.apk')
            if apk.is_symlink() or d['artifact_id']!=p.stem or d['version_code'] in found:raise ValueError('unexpected package')
            with apk.open('rb') as stream:
                if hashlib.file_digest(stream,'sha256').hexdigest()!=p.stem:raise ValueError('hash')
            found[d['version_code']]=p
        if found[current['version_code']].stem!=current['artifact_id']:raise ValueError('channel')
        for code in expired(list(found),current['version_code']):
            if not authorized():raise RuntimeError('paused')
            found[code].with_suffix('.apk').unlink()
            found[code].unlink()

def backups():
    import fcntl
    root=DESK/'backups'
    if root.resolve()!=root:raise ValueError('link')
    with (DESK/'.actions/deploy.lock').open('a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        rows=[]
        for p in root.glob('actions-*'):
            if not re.fullmatch('actions-[0-9a-f]{12}-[a-z0-9_]{8}',p.name) or p.is_symlink():continue
            names={f.name for f in p.iterdir()}
            required={'compose.yaml','deployment.json','data.tar.gz'}
            if not required<=names<=required|{'compose.actions.json'}:continue
            if not all(x.is_file() and not x.is_symlink() and x.stat().st_size for x in p.iterdir()):continue
            if not json.loads((p/'deployment.json').read_bytes())['commit'].startswith(p.name[8:20]):continue
            rows.append(p)
        rows.sort(key=lambda p:p.stat().st_mtime,reverse=True)
        for p in rows[:3]:subprocess.run(['/usr/bin/gzip','-t',str(p/'data.tar.gz')],check=True,timeout=60)
        for p in rows[3:]:
            if not authorized():raise RuntimeError('paused')
            for f in p.iterdir():f.unlink()
            p.rmdir()

def reclaimed(before,after):
    return max(0,after-before)

def usage():
    s=os.statvfs('/')
    used=s.f_blocks-s.f_bfree
    return used*100/(used+s.f_bavail),s.f_bavail*s.f_frsize

def run():
    import fcntl
    now=int(time.time())
    day=datetime.date.today().isoformat()
    lock=(WORK/'lock').open('a')
    fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
    if not authorized():return
    last=json.loads(RESULT.read_bytes()) if RESULT.exists() else {}
    percent,before=usage()
    daily=last.get('day')!=day or bool(last.get('failed'))
    weekly=now-last.get('cache',0)>=7*86400
    jobs=plan(percent,daily,weekly)
    if not daily and not weekly and (percent<75 or (now-last.get('ts',0)<3600 and percent<90)):return
    if percent>=90 and 'cache' in jobs and now-last.get('cache',0)<3600:jobs.remove('cache')
    commands={
        'rotate':['/usr/sbin/logrotate','-s',str(WORK/'web.state'),str(WORK/'web.rotate')],
        'journal':['/usr/bin/journalctl','--rotate','--vacuum-size=500M'],
        'packages':['/usr/bin/setpriv','--reuid=10001','--regid=10001','--clear-groups','--no-new-privs','/usr/bin/python3','-IB',str(HOME/'maintenance.py'),'packages'],
        'cache':['/usr/bin/docker','builder','prune','--force','--filter','until=336h']}
    failed=[]
    sizes={}
    for name in jobs:
        if not authorized():return
        try:
            if name=='backup':backups()
            elif name=='analyze':
                for key,path in [('sites','/opt/1panel/www/sites'),('desk',str(DESK)),('logs','/var/log')]:
                    sizes[key]=int(subprocess.check_output(['/usr/bin/du','-sx','-B1',path],timeout=25).split()[0])
            elif name in commands:
                cwd=DESK/'data/app-updates' if name=='packages' else HOME
                if cwd.resolve()!=cwd:raise ValueError('link')
                subprocess.run(commands[name],cwd=cwd,stdout=subprocess.DEVNULL,check=True,timeout=300)
        except Exception as e:
            failed.append(name)
            print(name,type(e).__name__,file=sys.stderr)
    pct,after=usage()
    tmp=RESULT.with_suffix('.tmp')
    tmp.write_text(json.dumps(dict(ts=now,day=day,cache=now if 'cache' in jobs and 'cache' not in failed else last.get('cache',0),
        before=round(percent,1),after=round(pct,1),freed=reclaimed(before,after),jobs=jobs,failed=failed,sizes=sizes)))
    tmp.chmod(0o644)
    tmp.replace(RESULT)

if __name__=='__main__':
    if sys.argv[1:]==['packages'] and os.getuid()==10001:packages()
    elif not sys.argv[1:] and os.getuid()==0:run()
    else:raise SystemExit(2)
