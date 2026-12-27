"""Host-side bounded operations. Only a MyDesk-authenticated decision can commit a plan."""
import hashlib
import base64
from contextlib import closing
import hmac
import http.client
import ipaddress
import io
import json
import os
from pathlib import Path,PurePosixPath
import re
import secrets
import shutil
import socket
import socketserver
import sqlite3
import subprocess
import tarfile
import tempfile
import time
import urllib.request
import urllib.error
from uuid import uuid4
if __package__:
    from . import host_script
    from .dns_provider import Provider
    from . import dns_site
    from . import repair_host,repair_la,project_scope,live_ops
else:
    import sys
    sys.path.insert(0,str(Path(__file__).resolve().parent))
    from dns_provider import Provider
    import host_script
    import dns_site
    import repair_host,repair_la,project_scope,live_ops

BASE=Path('/opt/myagent-ops')
STATE=BASE/'state'
VHOST=Path('/opt/1panel/www/conf.d')
WEBS=Path('/opt/1panel/www/sites')
ENV={'PATH':'/usr/bin:/bin:/usr/local/bin','HOME':str(STATE),'LC_ALL':'C','DOCKER_BUILDKIT':'1'}
IDENT=re.compile('[a-zA-Z0-9_-]{8,80}')
SAFE=re.compile('[a-zA-Z0-9][a-zA-Z0-9_.-]{0,78}')
BLOCKED=re.compile('mysql|pgsql|postgres|maria|redis|mongo|database|openresty|nginx|caddy|traefik|keycloak|mydesk|myagent|auth|1panel|proxy|vault|docker|containerd|(^|[-_.])db($|[-_.])',re.I)

def check(ok,message):
    if not ok:raise ValueError(message)

def sign(key,task,aid):
    return hmac.new(key,('mydesk-ops-v1/'+task+'/'+aid).encode(),'sha256').hexdigest()

def run(*args,timeout=22,cwd=None):
    proc=subprocess.run(args,env=ENV,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,timeout=timeout,
                        cwd=cwd,stdin=subprocess.DEVNULL,check=True)
    return proc.stdout.decode(errors='replace').strip()

def docker(*args,**kwargs):return run('docker',*args,**kwargs)

def repository(url):
    m=re.fullmatch(r'https://github\.com/([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9_][A-Za-z0-9_.-]{0,99})/?',url)
    check(m,'仅支持 GitHub 仓库根地址')
    return m[1]+'/'+m[2].removesuffix('.git')

def allowed_target(name):
    check(SAFE.fullmatch(name) and not BLOCKED.search(name),'该服务受保护，不能通过聊天直接操作')
    return name

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args):return None

def download(url,limit):
    request=urllib.request.Request(url,headers={'User-Agent':'MyDesk-Host-Manager/1'})
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    with opener.open(request,timeout=22) as response:
        blob=response.read(limit+1)
        check(len(blob)<=limit,'仓库超过部署大小限制')
        return blob

def extract(raw,dest):
    dest.mkdir(mode=0o700)
    total=0
    with tarfile.open(fileobj=io.BytesIO(raw),mode='r:gz') as z:
        for i,row in enumerate(z):
            check(i<8000,'仓库文件过多')
            parts=row.name.rstrip('/').split('/')
            check(not set(parts).intersection({'','.','..'}) and '\\' not in row.name and len(row.name)<600
                  and all(ord(c)>=32 for c in row.name),'仓库路径无效')
            check(row.isdir() or (row.isfile() and not row.issparse()),'不接受链接、设备或稀疏文件')
            if len(parts)==1:continue
            target=dest.joinpath(*parts[1:])
            if row.isdir():
                target.mkdir(parents=True,exist_ok=True)
                continue
            total+=row.size
            check(total<=140*1024**2 and row.size<=48*1024**2,'项目解压后过大')
            check(target.name not in ('.env','.npmrc','.pypirc','id_rsa','id_ed25519') and target.suffix not in ('.pem','.p12','.key'),'仓库含敏感配置，已停止')
            target.parent.mkdir(parents=True,exist_ok=True)
            with target.open('xb') as f:shutil.copyfileobj(z.extractfile(row),f)
            target.chmod(0o755 if row.mode&0o111 else 0o644)

def source(repo,sha,dest):
    check(re.fullmatch('[0-9a-f]{40}',sha),'提交版本无效')
    raw=download(f'https://codeload.github.com/{repo}/tar.gz/{sha}',35*1024**2)
    extract(raw,dest)
    return hashlib.sha256(raw).hexdigest()

def detect(root):
    if (root/'Dockerfile').is_file():
        contents=(root/'Dockerfile').read_text()
        check(len(contents)<64000 and not re.search(r'(?im)^\s*#\s*(syntax|escape)|^\s*(ADD|ONBUILD|VOLUME)\b|--mount|--network|--security',contents),
              'Dockerfile 使用了未开放的构建选项，需人工审阅')
        bases=re.findall(r'(?im)^\s*FROM\s+(\S+)',contents)
        check(bases and all(re.fullmatch(r'(?:python|node|nginx|alpine|busybox|golang|debian|ubuntu|httpd|eclipse-temurin|rust|caddy)(?::[a-zA-Z0-9_.-]+)?|scratch',b) for b in bases),
              '构建基础镜像不在允许清单内，需人工审阅')
        ports=re.findall(r'(?im)^\s*EXPOSE\s+(\d+)\b',contents)
        return 'docker',int(ports[-1]) if ports else 0
    for d in ('.','dist','public','docs'):
        if (root/d/'index.html').is_file() and not (d=='.' and (root/'package.json').is_file()):
            return 'static:'+d,8080
    raise ValueError('未找到可直接启动的根目录 Dockerfile 或静态站点。多服务项目需先适配。')

def inspect(name):
    allowed_target(name)
    try:
        raw=docker('inspect','--type','container','--format',
            '{{.Id}} {{.Name}} {{.State.Status}} {{with index .State "Health"}}{{.Status}}{{else}}none{{end}} {{.RestartCount}} {{.State.ExitCode}} {{.State.OOMKilled}}',name)
    except subprocess.CalledProcessError:raise ValueError('找不到指定容器，请先查询容器列表') from None
    parts=raw.split()
    check(len(parts)==7 and parts[1]=='/'+name,'必须使用完整容器名')
    return parts

def healthy(name):
    p=inspect(name)
    return p[2]=='running' and p[3] in ('none','healthy')

def http_ok(port,tries=12):
    for _ in range(tries):
        try:
            conn=http.client.HTTPConnection('127.0.0.1',port,timeout=2)
            try:
                conn.request('GET','/')
                if 200<=conn.getresponse().status<400:return True
            finally:conn.close()
        except (OSError,http.client.HTTPException):pass
        time.sleep(1)
    return False

def system_state(name):
    check(name in ('cron.service','motd-news.service','systemd-timesyncd.service'),'该系统单元不在允许恢复清单内')
    return run('systemctl','show','--value','-p','ActiveState','-p','ExecMainStatus',name).splitlines()

def diagnose(name):
    check(SAFE.fullmatch(name),'服务名称无效')
    if name.endswith('.service'):return repair_host.inspect(run,name)
    fields=inspect(name)
    return dict(summary=f'容器 {fields[2]}，健康 {fields[3]}，退出码 {fields[5]}，内存耗尽 {fields[6]}',
                repair=fields[2]=='exited' or fields[3]=='unhealthy')

def service_plan(name,action):
    if name.endswith('.service'):
        state=system_state(name)
        check(action=='repair' and 'failed' in state,'仅支持对已失败单元发起单次恢复')
        if name==repair_host.UNIT and '203' in state and Path('/run/systemd/system').exists():
            return repair_host.proposal(run)
        return dict(action='recover_unit',target=name,bound=state,description=
            f'北京服务器 · 单次恢复 {name}\n当前状态和退出码 {" / ".join(state)}。将重启该单元并复查，不安装软件、不改系统配置。')
    fields=inspect(name)
    state,health=fields[2:4]
    check(action in ('stop','start','restart','repair'),'未开放该操作')
    if action=='repair':
        check(state in ('exited','dead') or health=='unhealthy','没有明确停止或健康检查失败的证据，未重启')
    if action=='start':check(state=='exited','仅允许启动已停止的容器')
    if action in ('stop','restart'):check(state=='running','容器未在运行')
    check(state in ('exited','running'),'当前状态不允许恢复')
    verb={'stop':'停止','start':'启动','restart':'重启','repair':'恢复'}[action]
    return dict(action=action,target=name,bound=fields,description=(
        f'北京服务器 · {verb}容器 {name}\n当前 {state} / {health}，重启 {fields[4]} 次，退出码 {fields[5]}，内存耗尽 {fields[6]}。\n'
        +('会停止服务，需另行启动。' if action=='stop' else '可能短暂中断，操作后复查运行状态和可用健康检查。')+
        '不会删除容器、镜像、文件或数据卷。'))

def current(name):
    p=STATE/(name+'.json')
    return json.loads(p.read_bytes()) if p.exists() else None

def save(name,obj):
    p=STATE/(name+'.new')
    p.write_text(json.dumps(obj))
    p.replace(STATE/(name+'.json'))

def domain_config(domain,port):
    if not domain:return ''
    zone=os.environ.get('MYAGENT_SITE_ZONE','').strip().lower().rstrip('.')
    check(re.fullmatch(r'[a-z0-9-]+(?:\.[a-z0-9-]+)+',zone) and
          re.fullmatch(r'[a-z0-9][a-z0-9-]{0,55}\.'+re.escape(zone),domain),'仅支持本机已授权域名')
    path=WEBS/domain/'ssl'
    check(path.resolve()==path and (path/'fullchain.pem').is_file() and (path/'privkey.pem').is_file(),
          '缺少对应域名的证书，请先在 1Panel 配置。未发布。')
    cert=run('openssl','x509','-in',str(path/'fullchain.pem'),'-noout','-checkhost',domain,'-checkend','86400')
    check('does match' in cert,'域名与证书不匹配')
    for p in VHOST.glob('*.conf'):
        check(domain not in p.read_text(errors='ignore').lower(),'域名已有配置，拒绝覆盖')
    return ('server {\n listen 443 ssl;\n server_name '+domain+';\n ssl_certificate /www/sites/'+domain+
        '/ssl/fullchain.pem;\n ssl_certificate_key /www/sites/'+domain+'/ssl/privkey.pem;\n'
        ' location / { proxy_pass http://127.0.0.1:'+str(port)+'; proxy_set_header Host $host; proxy_set_header X-Forwarded-Proto https; }\n}\n')

def unit_ticket(action,data,aid):
    name=data['target']
    check(repair_la.unit_name(name) and re.fullmatch('[0-9a-f-]{36}',data['boot']),'节点身份或单元名称无效')
    check(action=='inspect' or (action=='restart' and repair_la.eligible_unit(name)),'受保护服务不可重启')
    t=dict(id=aid,until=int(time.time())+(115 if action=='inspect' else 215),boot=data['boot'],
           unit=name,op=action,stamp='0' if action=='inspect' else data['stamp'])
    sig=subprocess.check_output(['openssl','dgst','-sha256','-sign',str(BASE/'repair.pem')],
          input=repair_la.canonical(t),env=ENV,stderr=subprocess.DEVNULL,timeout=5)
    t['signature']=base64.b64encode(sig).decode()
    return t

def assets():
    # Only published site configuration leaves this process. Never export the environment.
    result={}
    zone=os.getenv("MYAGENT_SITE_ZONE","").strip().lower().rstrip(".")
    if re.fullmatch(r"[a-z0-9-]+(?:\.[a-z0-9-]+)+",zone):result["default_zone"]=zone
    for name,key in (("beijing","MYAGENT_PUBLIC_IPV4"),("la","MYAGENT_LA_PUBLIC_IPV4")):
        try:ip=ipaddress.IPv4Address(os.getenv(key,""))
        except ValueError:continue
        if ip.is_global and not ip.is_multicast:result[name]=str(ip)
    return result

def plan(data):
    if data.get('action')=='host_script':return host_script.prepare(data)
    action=data['action']
    if action=='live_change':return live_ops.prepare(data)
    if action in ('maintain','patch'):return project_scope.prepare(data,current,inspect,ENV)
    if action=='la_unit':
        name=data['target']
        check(repair_la.eligible_unit(name) and re.fullmatch('[0-9]{1,22}',data['stamp']) and int(data['stamp'])>0,'未能锁定可恢复的失败服务')
        return dict(action=action,target=name,boot=data['boot'],stamp=data['stamp'],
                    description=f'洛杉矶宿主机 · 单次恢复 {name}\n执行 systemctl restart {name}，可能中断相关连接。仅当同一开机周期、同一失败实例仍存在才执行。3 秒后复查状态。不重启主机。')
    if action=='la_kdump':
        diag=data['snapshot']
        check(repair_la.eligible(diag),'转储状态不适用，未派发。')
        return dict(action=action,boot=diag['boot'],description=
            '洛杉矶 · kdump.service 失败，内存约 1 GB，crashkernel=auto 预留为 0。\n'
            '建议停用 Kdump 开机启动并清除该单元失败状态，再核对已停用。不会重启主机或改内核参数。'
            '此方案会放弃内核崩溃转储，无法恢复转储能力。如需保留转储请拒绝，另安排内存预留和重启窗口。')
    if action=='dns':
        return dict(Provider().prepare(data['change']),action='dns')
    if action not in ('deploy','rollback'):return service_plan(data['target'],action)
    repo=repository(data['url'])
    name='agent-'+re.sub('[^a-z0-9-]','-',repo.split('/')[1].lower())[:33]+'-'+hashlib.sha256(repo.lower().encode()).hexdigest()[:8]
    old=current(name)
    if old:check(old['repo']==repo,'仓库归属不匹配')
    live=inspect(name)[0] if old else None
    if old:check(live==old['id'],'线上容器已发生变更，停止自动更新')
    if action=='rollback':
        check(old and old.get('previous'),'没有可用的回滚版本')
        return dict(action=action,repo=repo,name=name,bound=old,description=f'北京 · 回滚 {repo} 到上个验证版本，短暂切换服务，复查 HTTP。')
    sha=json.loads(download(f'https://api.github.com/repos/{repo}/commits/HEAD',3000000))['sha']
    with tempfile.TemporaryDirectory(dir=STATE) as tmp:
        root=Path(tmp)/'src'
        digest=source(repo,sha,root)
        kind,port=detect(root)
    inside=data.get('port') or port
    check(type(inside)==int and 0<inside<65536,'请明确项目容器内部端口')
    if kind.startswith('static'):inside=8080
    if old:
        outside=old['outside']
        check(not data.get('domain') or old.get('domain')==data['domain'],'更新不能同时更改原有域名')
    else:
        with socket.socket() as sock:
            sock.bind(('127.0.0.1',0))
            outside=sock.getsockname()[1]
    domain=old.get('domain','') if old else data.get('domain','')
    site=None
    if not old and not domain and data.get('auto_domain'):
        zone=os.getenv('MYAGENT_SITE_ZONE','').strip().lower().rstrip('.')
        check(zone,'请先配置 MYAGENT_SITE_ZONE，或指定仅本机部署')
        domain=dns_site.propose(repo,zone)
    if not old and domain:
        check(re.fullmatch(r'[a-z0-9][a-z0-9.-]{1,200}',domain) and '..' not in domain,'无效的子域名')
        if (WEBS/domain/'ssl/fullchain.pem').is_file():
            domain_config(domain,outside)
        else:
            try:site=dns_site.preview(domain)
            except ValueError as err:raise ValueError(f'{domain} 暂不能发布。{err}。可明确指定仅本机部署。') from None
    extra=('\n新增 '+domain+' A → '+site['ip']+'，默认线路，TTL '+str(site['change']['new']['TTL'])+
           ' 秒。授权申请和续期 Let’s Encrypt 证书，开放 HTTPS。失败时只删除本次新增且未被改动的 A 记录。') if site else ''
    return dict(action=action,repo=repo,name=name,sha=sha,digest=digest,kind=kind,inside=inside,
        outside=outside,domain=domain,site=site,bound=old,description=(
        f'北京服务器 · {"更新" if old else "新建"} {repo}\n提交 {sha}\n{name} · {kind} · 127.0.0.1:{outside} → {inside}\n'
        +(extra or ('新增 HTTPS 站点 '+domain if domain and not old else '沿用站点 '+domain if domain else '仅绑定本机，不开放公网端口'))+
        '\n将运行该提交的第三方代码。仅支持无状态服务，隔离网络、只读文件系统，限 256 MiB。健康检查失败撤回新容器。'))

def forward(name,outside,address,inside):
    folder=BASE/'relay'
    tmp=folder/(name+'.tmp')
    tmp.write_text(json.dumps([outside,address,inside]))
    tmp.chmod(0o644)
    tmp.replace(folder/(name+'.json'))

def internal(name):
    network='isolated-'+name
    try:meta=json.loads(docker('network','inspect',network))[0]
    except subprocess.CalledProcessError:
        docker('network','create','--internal','--label','myagent.project='+name,network)
        meta=json.loads(docker('network','inspect',network))[0]
    check(meta['Internal'] and meta['Labels'].get('myagent.project')==name,'网络归属不匹配')
    subnet=ipaddress.ip_network(meta['IPAM']['Config'][0]['Subnet'])
    return network,str(subnet[2])

def launch(tag,target,network,address,repo):
    return docker('run','-d','--name',target,'--label','myagent.repo='+repo,
        '--network',network,'--ip',address,'--cap-drop','ALL','--security-opt','no-new-privileges',
        '--memory','256m','--cpus','0.50','--pids-limit','96','--user','65532:65532',
        '--read-only','--tmpfs','/tmp:nosuid,noexec,nodev,size=32m','--restart','unless-stopped',
        '--log-opt','max-size=5m','--log-opt','max-file=2',
        tag,timeout=50)

def deploy(p,aid):
    repo,name,old=p['repo'],p['name'],p['bound']
    check(current(name)==old,'上一版本已变化')
    check(shutil.disk_usage('/').free>5*1024**3,'剩余磁盘不足 5 GiB')
    if p['action'] in ('maintain','patch'):
        tag='myagent-project:'+aid
        project_scope.build(p,tag,ENV,STATE,current,inspect)
        check(current(name)==old and inspect(name)[0]==old['id'],'目标发生变化，停止切换。')
        version=dict(inside=old['inside'],sha=old['sha'],image=docker('image','inspect','-f','{{.Id}}',tag))
    elif p['action']=='rollback':
        version=old['previous']
        check(docker('image','inspect','-f','{{.Id}}',version['image'])==version['image'],'回退镜像已不可用')
    else:
        tag='myagent-project:'+aid
        with tempfile.TemporaryDirectory(dir=STATE) as work:
            root=Path(work)/'src'
            check(source(repo,p['sha'],root)==p['digest'],'源码与审批版本不一致')
            kind,_=detect(root)
            check(kind==p['kind'],'项目类型变化')
            if kind.startswith('static:'):
                target=root/kind.split(':')[1]
                for f in list(target.rglob('*')):
                    if f.is_file() and (any(k.startswith('.') for k in f.relative_to(target).parts)
                        or f.suffix.lower() not in ('.html','.css','.js','.mjs','.json','.ico','.png','.jpg','.jpeg','.svg','.webp','.gif','.woff','.woff2','.ttf','.webmanifest','.txt','.avif')):
                        f.unlink()
                base=docker('inspect','-f','{{.Image}}','mydesk')
                for f in target.rglob('*'):f.chmod(0o755 if f.is_dir() else 0o644)
                recipe='FROM '+base+'\nWORKDIR /site\nCOPY . /site\nENTRYPOINT ["python","-m","http.server","8080","--bind","0.0.0.0"]\n'
                subprocess.run(['docker','build','--network=none','--pull=false','-f','-','-t',tag,str(target)],
                    env=dict(ENV,DOCKER_BUILDKIT='0'),input=recipe.encode(),stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=200,check=True)
            else:
                subprocess.run(['docker','build','--network=none','--pull','-t',tag,str(root)],env=ENV,
                    stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=420,check=True)
        metadata=json.loads(docker('image','inspect','-f','{{json .Config}}',tag))
        check(not metadata.get('Volumes'),'不允许自动创建卷')
        version=dict(inside=p['inside'],sha=p['sha'],image=docker('image','inspect','-f','{{.Id}}',tag))
    outside=old['outside'] if old else p['outside']
    domain=old.get('domain','') if old else p.get('domain','')
    site=p.get('site')
    vhost=domain_config(domain,outside) if domain and not old and not site else ''
    config=VHOST/(name+'.conf')
    has_site=False
    prior=None
    placed=False
    dns_id=None
    network,address=internal(name)
    relay=BASE/'relay'/(name+'.json')
    check(old or not relay.exists(),'转发规则已存在')
    try:
        if old:
            check(inspect(name)[0]==old['id'],'容器发生变化')
            prior=name+'-before-'+aid[:8]
            docker('rename',old['id'],prior)
            docker('stop',old['id'],timeout=50)
        else:
            check(name not in docker('ps','-a','--format','{{.Names}}').splitlines(),'目标名称已存在')
        placed=True
        cid=launch(version['image'],name,network,address,repo)
        forward(name,outside,address,version['inside'])
        time.sleep(1)
        check(http_ok(outside) and healthy(name),'新服务未通过 HTTP 或容器健康检查')
        if site:
            dns_id=dns_site.publish(site,outside,config)
            has_site=True
        if vhost:
            with config.open('x') as f:has_site=True;f.write(vhost)
            docker('exec','openresty','nginx','-t')
            docker('exec','openresty','nginx','-s','reload')
            time.sleep(1)
            run('curl','-fsS','--max-time','8','--resolve',domain+':443:127.0.0.1','-o','/dev/null','https://'+domain+'/')
        if old and domain:
            run('curl','-fsS','--max-time','10','--resolve',domain+':443:127.0.0.1','-o','/dev/null','https://'+domain+'/')
        save(name,dict(version,id=cid,repo=repo,outside=outside,domain=domain,dns_id=dns_id or (old or {}).get('dns_id'),
            previous={k:old[k] for k in ('image','sha','inside')} if old else None))
    except Exception:
        rollback_error=False
        if dns_id:
            try:dns_site.undo(site,Provider(),dns_id)
            except Exception:rollback_error=True
        if has_site:
            config.unlink()
            docker('exec','openresty','nginx','-s','reload')
        if placed:
            try:
                label=docker('inspect','-f','{{index .Config.Labels "myagent.repo"}}',name)
                if label==repo:docker('rm','-f',name)
            except subprocess.CalledProcessError:pass
        if prior:
            docker('rename',old['id'],name)
            docker('start',old['id'])
            forward(name,outside,address,old['inside'])
            check(http_ok(outside),'切换失败且原版本需要人工检查')
        elif placed:
            relay.unlink(missing_ok=True)
            if not old:
                try:docker('network','rm',network)
                except subprocess.CalledProcessError:pass
        if rollback_error:raise ValueError('保存部署失败，需手动核实本次 DNS 记录 '+str(dns_id))
        raise
    if prior:
        try:docker('rm',old['id'])
        except subprocess.CalledProcessError:pass
    return f'{name} 已上线，版本 {version["sha"][:12]}，本机 HTTP 验证通过。'+(
        'https://'+domain if domain else f'地址 http://127.0.0.1:{outside}，仅主机可访问。')

def execute(p,aid):
    if p['action']=='host_script':return host_script.execute(p,aid)
    if p['action']=='live_change':return live_ops.execute(p)
    if p['action']=='motd':return repair_host.execute(run,p['bound'])
    if p['action']=='dns':return Provider().apply(p)
    if p['action'] in ('deploy','rollback','maintain','patch'):return deploy(p,aid)
    name=p['target']
    if p['action']=='recover_unit':
        check(system_state(name)==p['bound'],'服务状态已变化，未重启')
        try:run('systemctl','restart',name,timeout=45)
        except subprocess.CalledProcessError:pass
        after=system_state(name)
        check(('active' in after or 'inactive' in after) and '0' in after,'服务未恢复，需检查依赖或配置，已停止重试。')
        return name+' 已复核，当前状态和退出码 '+' / '.join(after)
    snapshot=inspect(name)
    check(snapshot==p['bound'],'目标状态发生变化，未执行')
    action=p['action']
    if action=='repair':action='start' if snapshot[2]=='exited' else 'restart'
    docker(action,snapshot[0],timeout=50)
    time.sleep(2)
    if action=='stop':
        check(inspect(name)[2]=='exited','未确认已停止')
        return name+' 已停止。'
    for _ in range(15):
        if healthy(name):
            return name+' 容器已运行。'+('健康检查通过。' if inspect(name)[3]=='healthy' else '未配置应用健康检查，请另行核实业务。')
        time.sleep(2)
    raise ValueError('容器未恢复到正常状态，已停止尝试，请检查应用依赖。')

class Broker:
    def __init__(self,path,key):
        self.path,self.key=path,key

    def legacy_dns_targets(self,targets):
        matched={}
        path=(self.path/'plans.sqlite3').resolve().as_uri()+'?mode=ro'
        try:
            with closing(sqlite3.connect(path,uri=True,timeout=1)) as db:
                for event,target in targets.items():
                    approval=target.get('approval','')
                    if not isinstance(approval,str) or not re.fullmatch('[0-9a-f]{32}',approval):continue
                    row=db.execute("SELECT body,result FROM plans WHERE id=? AND status='pending_dns'",(approval,)).fetchone()
                    if not row:continue
                    try:plan=json.loads(row[0])
                    except (TypeError,ValueError):continue
                    if not isinstance(plan,dict) or plan.get('action')!='dns' or plan.get('op') not in ('create','modify'):continue
                    description,zone=plan.get('description'),plan.get('zone')
                    if not all(isinstance(value,str) for value in (description,zone,row[1])):continue
                    detail=(description+'\n'+row[1])[:2500]
                    if hashlib.sha256(detail.encode()).hexdigest()!=target.get('detail_hash'):continue
                    # Only these legacy receipts prove that DNSPod returned the record after the write.
                    receipt=re.fullmatch(r'DNSPod 已受理，记录 ID ([1-9][0-9]{0,18})。'
                                         r'(?:权威已更新，递归缓存待刷新|权威解析未全部匹配或暂不可验证)。',row[1])
                    if receipt:matched[event]=(zone,int(receipt[1]))
        except sqlite3.Error:pass
        return matched

    def dns_notice_states(self,targets):
        check(isinstance(targets,dict) and 0<len(targets)<=10,'待核对的 DNS 通知数量无效')
        refs,legacy={},{}
        for event,target in targets.items():
            if not isinstance(target,dict):continue
            zone,rid=target.get('zone'),target.get('id')
            if isinstance(zone,str) and type(rid)==int and rid>0:
                refs[event]=(zone,rid)
            elif 'approval' in target:
                legacy[event]=target
        if legacy:refs.update(self.legacy_dns_targets(legacy))
        records={}
        for zone,rid in refs.values():records.setdefault(zone,set()).add(rid)
        missing=Provider().missing_records({zone:list(ids) for zone,ids in records.items()}) if records else {}
        return {event:'missing' if rid in missing[zone] else 'present'
                for event,(zone,rid) in refs.items() if zone in missing}

    def handle(self,data):
        task=data['request_id']
        check(IDENT.fullmatch(task),'请求编号无效')
        if data['op']=='live_probe':return live_ops.probe(data)
        if data['op']=='assets':return assets()
        if data['op']=='la_inspect':return unit_ticket('inspect',data,uuid4().hex)
        if data['op']=='diagnose':return diagnose(data['target'])
        if data['op']=='scopes':return project_scope.catalog(current)
        if data['op']=='read_project':return project_scope.read_file(data['target'],data['path'],current,inspect,ENV)
        slot=data.get('slot')
        check(slot is None or type(slot)==int and 0<=slot<6,'审批序号无效')
        dbtask=task if slot is None else task+'#'+str(slot)
        if data['op']=='dns_read':
            query=data['query']
            if query['what']=='notice_states':return self.dns_notice_states(query['targets'])
            return Provider().read(query)
        with closing(sqlite3.connect(self.path/'plans.sqlite3',timeout=4)) as db, db:
            db.execute('CREATE TABLE IF NOT EXISTS plans(id TEXT PRIMARY KEY,task TEXT UNIQUE,expires INTEGER,body TEXT,status TEXT,result TEXT)')
            if data['op']=='prepare':
                info=plan(data)
                if info.get('action')=='host_script':
                    db.execute('BEGIN IMMEDIATE')
                    rows=db.execute("SELECT body FROM plans WHERE task=? OR task GLOB ?",(task,task+'#[0-5]'))
                    prior=[json.loads(row[0]) for row in rows]
                    scripts=[p for p in prior if p.get('action')=='host_script']
                    check(not any(p.get('digest')==info['digest'] for p in scripts),'相同脚本已经申请过，本轮不重复审批。')
                    check(info['phase'] in ('inspect','change'),'未知执行阶段')
                    check(info['phase']!='inspect' or not scripts,'本轮已采集过现场信息，不再发起诊断审批。')
                aid=uuid4().hex
                db.execute('INSERT INTO plans VALUES(?,?,?,?,?,?)',(aid,dbtask,int(time.time())+900,json.dumps(info),'pending',''))
                return dict(approval_id=aid,description=info['description'],sensitive=bool(info.get('sensitive')))
            aid=data['approval_id']
            check(data['op']=='commit' and re.fullmatch('[0-9a-f]{32}',aid) and
                  hmac.compare_digest(sign(self.key,task,aid),data.get('proof','')),'缺少授权')
            db.execute('BEGIN IMMEDIATE')
            row=db.execute('SELECT body,status,result,expires FROM plans WHERE task=? AND id=?',(dbtask,aid)).fetchone()
            check(row and row[3]>time.time(),'审批过期')
            if row[1]!='pending':
                result=dict(message=row[2] or '正在处理或结果待核实，未重复派发。',ok=row[1]=='done')
                dns=json.loads(row[0]).get('dns_result')
                if dns:result.update(ok=True,pending=row[1]=='pending_dns',dns=dns)
                return result
            bound=json.loads(row[0])
            if bound.get('sensitive') and not bound.get('reviewed'):
                second=uuid4().hex
                bound['reviewed']=True
                db.execute('UPDATE plans SET id=?,body=? WHERE id=?',(second,json.dumps(bound),aid))
                return dict(approval_id=second,description=bound['description'])
            db.execute("UPDATE plans SET status='running' WHERE id=?",(aid,))
            db.commit()
            dns=None
            try:
                if bound.get('action')=='la_unit':
                    ticket=unit_ticket('restart',bound,aid)
                    db.execute("UPDATE plans SET status='dispatched',result='已签发，等待洛杉矶节点复核' WHERE id=?",(aid,))
                    return dict(ticket=ticket)
                if bound.get('action')=='la_kdump':
                    ticket=dict(id=aid,until=int(time.time())+220,boot=bound['boot'])
                    sig=subprocess.check_output(['openssl','dgst','-sha256','-sign',str(BASE/'repair.pem')],
                        input=repair_la.canonical(ticket),env=ENV,stderr=subprocess.DEVNULL,timeout=5)
                    ticket['signature']=base64.b64encode(sig).decode()
                    db.execute("UPDATE plans SET status='dispatched',result='已签发，需核对节点回执' WHERE id=?",(aid,))
                    return dict(ticket=ticket)
                message=execute(bound,aid)
                status='done'
                if bound.get('action')=='dns':
                    receipt=message
                    message=f"DNSPod 已受理，记录 ID {receipt['id']}。"+receipt['detail']+'。'
                    status='done' if receipt['verified'] else 'pending_dns'
                    dns={k:receipt[k] for k in ('zone','id','confirmed')}
                if bound.get('action')=='host_script' and not message.startswith('退出码 0\n'):status='failed'
            except Exception as e:
                status='failed'
                message=str(e) if type(e)==ValueError else '执行未完成，请核对构建、端口和原服务状态，未自动重试。'
            if dns:bound['dns_result']=dns
            db.execute('UPDATE plans SET status=?,result=?,body=? WHERE id=?',
                       (status,message,json.dumps(bound) if dns else row[0],aid))
            result=dict(ok=status in ('done','pending_dns'),pending=status=='pending_dns',message=message)
            if dns:result['dns']=dns
            return result

class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(8)
        try:out=self.server.broker.handle(json.loads(self.rfile.readline(65536)))
        except Exception as e:
            out={'error':str(e) if type(e)==ValueError else '无法核实目标或读取公开仓库，未提交操作。'}
        self.wfile.write(json.dumps(out).encode()+b'\n')

if __name__=='__main__':
    os.umask(0o077)
    path=BASE/'run/control.sock'
    if path.is_socket():path.unlink()
    with socketserver.UnixStreamServer(str(path),Handler) as server:
        server.broker=Broker(STATE,(BASE/'sign.key').read_bytes())
        os.chown(path,0,10001)
        path.chmod(0o660)
        server.serve_forever()
