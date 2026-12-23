"""Fixed live probes. Mutations are bound to one signed, human-reviewed plan."""
import base64, json, re, subprocess, hashlib, time, os
from pathlib import Path
from uuid import uuid4

ENV={'PATH':'/usr/bin:/bin','LC_ALL':'C','HOME':'/nonexistent'}
NAME=r'[A-Za-z0-9][A-Za-z0-9_.-]{0,90}'
PROTECTED=re.compile(r'(?i)mydesk|myagent|docker|containerd|mysql|postgres|redis|mongo|proxy|auth|vault|openresty|1panel|keycloak|ssh|systemd|network|firewall|ufw|dbus|sudo|kube|cron|kdump|nginx|maria|(^|[-_.])db($|[-_.])')
FIXED={'disk':['df','-hT','/','/opt'],'memory':['free','-m'],'uptime':['uptime'],
       'failed':['systemctl','--failed','--no-pager','--plain','--no-legend'],
       'projects':['docker','ps','-a','--format','{{.Names}} {{.State}} {{.Status}}'],
       'stats':['docker','stats','--no-stream','--format','{{.Name}} {{.CPUPerc}} {{.MemUsage}} {{.PIDs}}'],
       'processes':['ps','-eo','pid,comm,pcpu,pmem','--sort=-pcpu']}
FIELDS=['Id','LoadState','ActiveState','SubState','Result','ExecMainStatus','NRestarts','MemoryCurrent','InvocationID','FragmentPath','NeedDaemonReload','UnitFileState','StateChangeTimestampMonotonic']
FMT='{"id":{{json .Id}},"user":{{json .Config.User}},"running":{{json .State.Running}},"started":{{json .State.StartedAt}},"name":{{json .Name}},"privileged":{{json .HostConfig.Privileged}},"caps":{{json .HostConfig.CapAdd}},"security":{{json .HostConfig.SecurityOpt}},"net":{{json .HostConfig.NetworkMode}},"pid":{{json .HostConfig.PidMode}},"devices":{{json .HostConfig.Devices}},"ipc":{{json .HostConfig.IpcMode}},"mounts":{{json .Mounts}}}'

def require(ok,msg='目标或命令不适用'):
    if not ok:raise ValueError(msg)

def command(kind,target):
    if kind in FIXED and not target:return FIXED[kind]
    require(re.fullmatch(NAME,target))
    if kind=='service' and target.endswith('.service'):
        return ['systemctl','show','--no-pager','-p',','.join(FIELDS),target]
    if kind=='package' and re.fullmatch('[a-z0-9][a-z0-9.-]{1,60}',target):
        return ['apt-cache','policy',target]
    if kind=='container':
        return ['docker','inspect','--type','container','--format',FMT,target]
    raise ValueError('未支持的查询')

def call(argv,timeout=12,data=None):
    try:
        p=subprocess.run(argv,input=data if data is not None else b'',env=ENV,stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL,timeout=timeout)
    except (subprocess.TimeoutExpired,OSError):
        raise ValueError('命令超时或不可用，未自动重试，请重新核实状态。') from None
    require(p.returncode==0,'命令失败，退出码 %d，请核实目标与运行环境。'%p.returncode)
    return p.stdout.decode('utf8','replace').strip()

def container(target):
    info=json.loads(call(command('container',target)))
    require(info['name']=='/'+target,'请使用容器全名')
    if info['running'] and not re.fullmatch(r'[1-9][0-9]*:[1-9][0-9]*',info['user']):
        pid=call(['docker','inspect','-f','{{.State.Pid}}',info['id']])
        require(pid.isdigit() and int(pid)>1)
        status=Path('/proc',pid,'status').read_text()
        ids=[re.search(r'(?m)^'+k+r':\s+(\d+)',status)[1] for k in ('Uid','Gid')]
        require(pid==call(['docker','inspect','-f','{{.State.Pid}}',info['id']]))
        info['user']=':'.join(ids)
    if info['user'].split(':')[0]=='0':info['user']='65534:65534'
    info['mounts'].sort(key=lambda m:m['Destination'])
    return info

def guard(info):
    require(info['running'] and re.fullmatch('[a-f0-9]{64}',info['id']))
    require(not (info['privileged'] or info['caps'] or info.get('devices')))
    require(not info['pid'] and info['net'] not in ('host','default-host') and not info['net'].startswith('container:')
            and info.get('ipc')!='host' and all(x.startswith('no-new-privileges') for x in info['security'] or []),'容器共享宿主权限，不开放脚本')
    require(re.fullmatch(r'[1-9][0-9]{0,7}(:[1-9][0-9]{0,7})?',info['user']),'容器需使用明确的非 root 数字用户')
    for m in info['mounts']:
        if m["Type"]=="tmpfs":continue
        s=m["Source"]
        if m['Type']=='volume' and m.get('Driver')=='local' and re.fullmatch(NAME,m.get('Name','')):
            require(s=='/var/lib/docker/volumes/'+m['Name']+'/_data' and
                    call(['docker','volume','inspect','-f','{{if .Options}}custom{{else}}local{{end}}',m['Name']])=='local','不支持自定义卷')
            continue
        if not m['RW'] and m['Type']=='bind' and re.fullmatch(r'/opt/[a-zA-Z0-9_-]+',s) and not PROTECTED.search(s) and os.path.realpath(s)==s:continue
        require(m['Type']=='bind' and re.fullmatch(r'/opt/[a-zA-Z0-9_-]+/(data|storage|game|uploads|logs)(/[a-zA-Z0-9_-]+)*',s)
                and not PROTECTED.search(s) and Path(s).as_posix()==s and (os.name=='nt' or os.path.realpath(s)==s),'挂载超出项目数据范围')

def source(code):
    require(isinstance(code,str) and code.strip() and len(code.encode())<=2200
            and all(c=='\n' or c.isprintable() for c in code)
            and not re.search('(?i)sk-proj-|ghp_|private.key|bearer |password=|secret=|token=',code),'脚本过长、含不可见字符或疑似凭据')
    return code

def signals(text):
    patterns={'timeout':'timeout|timed out','refused':'connection refused','permission':'permission denied|forbidden',
              'memory':'oom|out of memory','storage':'no space left|read.only file system','missing':'not found|no such file|no module named',
              'database':'database is locked|too many connections','crash':'segfault|panic|traceback','tls':'certificate|ssl error',
              'dns':'name resolution|no such host','config':'syntax error|invalid config','port':'address already in use'}
    return {k:n for k,v in patterns.items() if (n:=len(re.findall(v,text,re.I)))}

def query(kind,target):
    if kind=='logs':
        require(re.fullmatch(NAME,target))
        args=(['journalctl','--no-pager','-n','100','-u',target,'--since=-1h','-o','cat']
              if target.endswith('.service') else ['docker','logs','--since','1h','--tail','100',target])
        with subprocess.Popen(['timeout','6',*args],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,env=ENV) as proc:
            raw=proc.stdout.read(131072)
            if len(raw)==131072:proc.kill()
            else:require(proc.wait()==0,'无法读取该服务的日志')
        return dict(last_hour=signals(raw.decode('utf8','replace')),truncated=len(raw)==131072)

    if kind=='container':
        x=container(target)
        try:guard(x); ready=not PROTECTED.search(target)
        except ValueError:ready=False
        return dict(name=target,instance=x['id'][:12],running=x['running'],started=x['started'],
                    script_eligible=ready,run_as=x['user'] if ready else None,volumes=[m['Destination'] for m in x['mounts']][:12])
    raw=call(command(kind,target))
    if kind=='package':raw='\n'.join(x for x in raw.splitlines() if x.strip().startswith(('Installed:','Candidate:')))
    if kind=='processes':raw='\n'.join(raw.splitlines()[:24])
    return dict(output=raw[:4800])

def probe(data):
    kind,target=data['kind'],data.get('target','')
    sample=query(kind,target)
    if not data.get('code'):return sample
    code=source(data['code'])
    lang=data.get('language','python')
    require(lang in ('sh','python'))
    # Fresh process with an empty read-only root. Only binaries/libraries and a bounded sample are supplied.
    base=Path('/opt/myagent-ops/state/empty')
    base.mkdir(mode=0o755,exist_ok=True)
    base.chmod(0o755)
    unit='myagent-probe-'+uuid4().hex
    args=['systemd-run','--expand-environment=no','--pipe','--wait','--quiet','--collect','--unit='+unit]
    for prop in ['DynamicUser=yes','RootDirectory='+str(base),'MountAPIVFS=yes','PrivateNetwork=yes',
                 'PrivateDevices=yes','ProtectSystem=strict','ProtectProc=invisible','ProcSubset=pid',
                 'TemporaryFileSystem=/run:size=1M /tmp:size=8M','BindReadOnlyPaths=/usr/bin /usr/lib /usr/lib64 /bin /lib /lib64',
                 'NoNewPrivileges=yes','CapabilityBoundingSet=','RestrictAddressFamilies=AF_UNIX','RestrictNamespaces=yes','LimitCORE=0','SystemCallErrorNumber=EPERM',
                 'ProtectKernelTunables=yes','ProtectKernelModules=yes','ProtectControlGroups=yes','RestrictSUIDSGID=yes',
                 'SystemCallFilter=@system-service','SystemCallFilter=~@network-io @privileged @mount @reboot @swap @raw-io',
                 'MemoryMax=96M','CPUQuota=50%','RuntimeMaxSec=7','TimeoutStopSec=1','TasksMax=10','LimitFSIZE=8388608']:
        args.extend(['-p',prop])
    args+=['/usr/bin/env','-i','PATH=/usr/bin:/bin','LC_ALL=C.UTF-8']
    interpreter=['/usr/bin/python3','-IB'] if lang=='python' else ['/bin/sh','-eu']
    args+=['/bin/sh','-ec','read -r src; echo "$src" | base64 -d > /tmp/job; exec "$@" /tmp/job','probe',*interpreter]
    with subprocess.Popen(args,env=ENV,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT) as p:
        try:
            p.stdin.write(base64.b64encode(code.encode())+b'\n'+json.dumps(sample).encode());p.stdin.close()
            output=p.stdout.read(5000)
            if len(output)>=5000:p.stdout.close()
            rc=p.wait(timeout=12)
        finally:
            if p.poll() is None:p.kill()
    return dict(exit=rc,output=output.decode('utf8','replace'),sample=sample)

def binding(kind,target):
    require(re.fullmatch(NAME,target) and not PROTECTED.search(target),'受保护的基础服务不能执行此操作')
    if kind=='container':
        info=container(target);guard(info)
        if info['user'].split(':')[0]=='0':info['user']='65534:65534'
    info['mounts'].sort(key=lambda m:m['Destination'])
    return info
    if kind=='service':
        state=dict(line.split('=',1) for line in call(command(kind,target)).splitlines() if '=' in line)
        require(state['Id']==target and state['ActiveState']=='failed' and state['NeedDaemonReload']=='no'
                and state['FragmentPath'].startswith(('/etc/systemd/system/','/usr/lib/systemd/system/','/lib/systemd/system/')),'仅恢复当前失败且已加载的服务')
        state.pop('MemoryCurrent',None)
        state['unit_hash']=hashlib.sha256(call(['systemctl','cat','--no-pager',target]).encode()).hexdigest()
        return state
    require(kind=='package')
    report=query(kind,target)['output']
    match=re.search(r'Candidate: ([\w.:+~-]+)',report)
    require('Installed: (none)' in report and match,'仅安装本机软件源中尚未安装的包')
    pkg=target+'='+match[1]
    changes=call(['apt-get','-s','--no-install-recommends','--no-remove','install',pkg])
    actions=[x for x in changes.splitlines() if x.startswith(('Inst ','Remv ','Purg '))]
    require(len(actions)==1 and actions[0].startswith('Inst '+target+' ('),'不允许连带安装依赖、升级或卸载其他包')
    return dict(pkg=pkg,plan=actions[0])

def prepare(data):
    kind,target=data['kind'],data['target']
    code,lang=data.get('code',''),data.get('language','')
    if kind=='container':
        require(lang in ('sh','python'));source(code)
    else:require(not code and not lang)
    bound=binding(kind,target)
    if kind=='container':
        detail=f"在运行中容器 {bound['id'][:12]} 内以 UID/GID {bound['user']} 执行 {lang}。可访问应用数据、网络和凭据，可能永久修改数据，无法自动撤销。请核对备份与脚本。\n---\n{code}\n---"
    elif kind=='package':detail='系统软件源安装 '+bound['pkg']+'，安装脚本以系统权限运行，可能更改服务，不能自动回退。'
    else:detail='重启失败的系统服务，可能造成短暂中断，执行后检查退出状态。'
    return dict(action='live_change',kind=kind,target=target,code=code,language=lang,bound=bound,sensitive=True,
                description='北京 · '+target+'\n'+detail)

def execute(plan):
    require(binding(plan['kind'],plan['target'])==plan['bound'],'目标状态或版本发生变化，已取消')
    return apply(plan)

def apply(plan):
    kind,target,b=plan['kind'],plan['target'],plan['bound']
    if kind=='container':
        cmd=['python3','-I','-'] if plan['language']=='python' else ['sh','-eu','-s']
        proc=subprocess.run(['docker','exec','-i','--user',b['user'],b['id'],'timeout','-k','3','60',*cmd],
                            env=ENV,input=plan['code'].encode(),stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=72)
        require(proc.returncode==0,f'脚本退出码 {proc.returncode}，请核实容器内解释器、timeout 和执行结果，可能已有部分修改。')
        now=container(target)
        require(now['id']==b['id'] and now['running'] and now['started']==b['started'],'执行后容器状态变化，需复核')
        return target+' 脚本退出码 0，原实例仍在运行。未验证业务数据，请独立复核。'
    if kind=='package':
        call(['systemd-run','--wait','--quiet','--collect','-p','RuntimeMaxSec=300','--setenv=DEBIAN_FRONTEND=noninteractive',
              '/usr/bin/apt-get','-y','--no-install-recommends','--no-remove','--no-upgrade','install',b['pkg']],330)
        require('Installed: '+b['pkg'].split('=',1)[1] in query('package',target)['output'],'安装版本需复核')
        return '已核实安装 '+b['pkg']
    call(['systemctl','restart',target],60)
    time.sleep(2)
    state=call(command('service',target))
    require('ActiveState=active\n' in state+'\n' and 'Result=success' in state,'服务未持续运行，请查看最新状态')
    return target+' 已恢复 active，Result=success。'
