# -*- coding: utf-8 -*-
"""CentOS 7. Signed, expiring unit diagnostics and single-use recovery."""
from __future__ import unicode_literals
import base64
import json
import os
import re
import stat
import subprocess
import tempfile
import time

INBOX='/var/lib/myagent-node/kdump.json'
RECEIPT='/run/myagent-kdump.json'
STORE='/var/lib/myagent-repair'
KEY='/etc/myagent/repair.pub'
UNIT='kdump.service'

def run(*args):
    return subprocess.check_output(['/usr/bin/timeout','10','/usr/bin/systemctl']+list(args)+[UNIT],
                                   stderr=subprocess.STDOUT).decode('ascii','replace')

def read(path):
    with open(path,'rb') as f:return f.read().decode('ascii','replace').strip()

def snapshot():
    raw=run('show','-p','ActiveState','-p','UnitFileState','-p','ExecMainStatus')
    prop=dict(line.split('=',1) for line in raw.splitlines() if '=' in line)
    return dict(state=prop['ActiveState'],enabled=prop['UnitFileState'],exit=int(prop['ExecMainStatus']),
                reserved=int(read('/sys/kernel/kexec_crash_size')),auto='crashkernel=auto' in read('/proc/cmdline').split(),
                memory=int(read('/proc/meminfo').split()[1]),boot=read('/proc/sys/kernel/random/boot_id'))

def eligible(s):
    return (isinstance(s,dict) and s.get('state')=='failed' and s.get('enabled')=='enabled'
            and s.get('exit')==1 and s.get('auto') is True and s.get('reserved')==0
            and 0<s.get('memory',0)<1200000 and re.match(r'^[a-f0-9-]{36}\Z',s.get('boot','')) is not None)

def unit_name(name):
    return bool(re.match(r'^[A-Za-z0-9][A-Za-z0-9_.@-]{0,80}\.service\Z',name))

def eligible_unit(name):
    return unit_name(name) and not re.search(r'(?i)sshd?|network|firewall|iptables|systemd|auditd|myagent|kdump|dbus|polkit|cloud-|docker|containerd|database|mysql|postgres|redis|maria|mongo|login|getty|sudo|reboot|shutdown|poweroff|rescue|emergency|qemu|initrd',name)

def unit_state(name):
    if not unit_name(name):raise ValueError()
    args=['/usr/bin/timeout','6','/usr/bin/systemctl','show',name]
    for k in ['Id','ActiveState','Result','ExecMainStatus','ExecMainStartTimestampMonotonic','NeedDaemonReload','LoadState','FragmentPath']:
        args.extend(['-p',k])
    out=subprocess.check_output(args,stderr=subprocess.STDOUT).decode('ascii','replace')
    d=dict(x.split('=',1) for x in out.splitlines() if '=' in x)
    if d.get('Id')!=name or d.get('LoadState')!='loaded':raise ValueError()
    return dict(state=d['ActiveState'],result=d['Result'],exit=int(d['ExecMainStatus']),
                stamp=d.get('ExecMainStartTimestampMonotonic','0'),
                local=d.get('NeedDaemonReload')=='no' and d['FragmentPath'].startswith(('/etc/systemd/system/','/usr/lib/systemd/system/')))

def info(name):
    d=unit_state(name)
    d['can_restart']=bool(d['local'] and eligible_unit(name) and d['state']=='failed' and int(d['stamp'])>0)
    try:
        out=subprocess.check_output(['/usr/bin/timeout','6','/usr/bin/journalctl','--no-pager','-b','--since=-1h','-u',name,'-n','80','-o','cat'],stderr=subprocess.STDOUT).decode('utf8','replace')
        d['errors']={k:len(re.findall(v,out,re.I)) for k,v in [('denied','permission denied|forbidden'),('timeout','timeout|timed out'),('oom','out of memory|oom'),('port','address already in use'),('missing','no such file|not found'),('tls','certificate|ssl error'),('config','syntax error|invalid config'),('connect','connection refused|no route')]}
    except (OSError,subprocess.CalledProcessError):d['errors']=None
    return d

def retry(t):
    name=t['unit']
    if not eligible_unit(name):return False
    before=unit_state(name)
    if before['stamp']!=t['stamp'] or before['state']!='failed' or not before.get('local') or int(t['stamp'])<=0:return False
    if time.time()>=t['until']:return False
    subprocess.check_call(['/usr/bin/timeout','30','/usr/bin/systemctl','restart',name])
    time.sleep(3)
    after=unit_state(name)
    return after['state']=='active' and after['result']=='success' and after['stamp']!=before['stamp']

def canonical(t):
    if 'op' in t:
        if t['op'] not in ('inspect','restart') or not unit_name(t['unit']) or not re.match(r'^[0-9]{1,22}\Z',t['stamp']):raise ValueError()
        return ('myagent/la/unit/v1/%s/%d/%s/%s/%s/%s'%(t['id'],t['until'],t['boot'],t['op'],t['unit'],t['stamp'])).encode('ascii')
    return ('myagent/la/disable-kdump/v1/%s/%d/%s'%(t['id'],t['until'],t['boot'])).encode('ascii')

def verify(t):
    if not (re.match(r'^[a-f0-9]{32}\Z',t['id']) and re.match(r'^[a-f0-9-]{36}\Z',t['boot'])
            and type(t['until']) is int and time.time()<t['until']<=time.time()+330):return False
    with tempfile.NamedTemporaryFile(dir=STORE) as sig:
        sig.write(base64.b64decode(t['signature']))
        sig.flush()
        proc=subprocess.Popen(['/usr/bin/openssl','dgst','-sha256','-verify',KEY,'-signature',sig.name],
                              stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        proc.communicate(canonical(t))
        return proc.returncode==0

def restore(t):
    if not verify(t):return
    nonce=os.path.join(STORE,t['id'])
    if os.path.exists(nonce):return
    os.close(os.open(nonce,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600))
    ok=False
    extra={}
    try:
        if 'op' in t:
            if t['boot']!=read('/proc/sys/kernel/random/boot_id'):return
            if t['op']=='inspect':
                extra['detail']=info(t['unit'])
                ok=True
            elif t['op']=='restart':ok=retry(t)
            return
        before=snapshot()
        if eligible(before) and before['boot']==t['boot'] and time.time()<t['until']:
            run('disable')
            try:
                if snapshot()['enabled']!='disabled':raise ValueError()
                run('reset-failed')
                after=snapshot()
                ok=after['enabled']=='disabled' and after['state']=='inactive'
            finally:
                if not ok:run('enable')
    except (OSError,ValueError,KeyError,subprocess.CalledProcessError):ok=False
    finally:
        fd,path=tempfile.mkstemp(dir=os.path.dirname(RECEIPT))
        with os.fdopen(fd,'wb') as stream:
            stream.write(json.dumps(dict(id=t['id'],ok=ok,**extra)).encode('ascii'))
        os.chmod(path,0o644)
        os.rename(path,RECEIPT)

if __name__=='__main__':
    fd=os.open(INBOX,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
    with os.fdopen(fd,'rb') as f:
        if stat.S_ISREG(os.fstat(fd).st_mode):restore(json.loads(f.read(2048)))
