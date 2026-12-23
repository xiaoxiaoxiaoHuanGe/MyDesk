"""Auto-discovered deployments with optional root restrictions, fixed options and offline, hash-pinned wheels."""
from pathlib import Path
import re
import os
import hashlib
import json
import subprocess
import tempfile
import io
import tarfile
import ast

ROOT=Path('/opt/myagent-ops/projects')
NAME=re.compile('agent-[a-z0-9-]{1,34}-[a-f0-9]{8}')
OPTION=re.compile('[a-zA-Z0-9_.:/-]{1,80}')
KEY=re.compile('[A-Z][A-Z0-9_]{0,60}')
DENY=re.compile('^(LD_|DYLD_|PYTHON|PATH|NODE_OPTIONS|BASH_ENV|ENV$)|TOKEN|KEY|SECRET|PASSWORD|CREDENTIAL|COOKIE')

def trusted(path):
    s=path.stat()
    if s.st_uid or s.st_mode&0o022 or path.resolve()!=path:raise ValueError('项目授权文件权限不安全。')

STATE=Path('/opt/myagent-ops/state')

def permits(spec,path):
    return valid(path) and (path in spec['editable'] or (spec.get('automatic') and path.endswith('.py')))

def catalog(current):
    result={}
    for path in sorted(STATE.glob('agent-*.json'))[:100]:
        name=path.stem
        if not NAME.fullmatch(name) or (ROOT/(name+'.json')).exists():continue
        old=current(name)
        if old and old.get('repo') and old.get('sha'):
            result[name]=dict(repo=old['repo'],version=old['sha'][:12],automatic=True,
                settings={},wheels={},editable=[],scope='/app/ 或 /site/ 下小型 Python 源文件')
    if not ROOT.exists():return result
    trusted(ROOT)
    for path in sorted(ROOT.glob('agent-*.json'))[:30]:
        name=path.stem
        if not NAME.fullmatch(name):continue
        trusted(path)
        old=current(name)
        spec=json.loads(path.read_bytes())
        if old and old['repo']==spec['repo']:
            result[name]=dict(repo=old['repo'],version=old['sha'][:12],
                settings={k:v for k,v in spec.get('settings',{}).items() if KEY.fullmatch(k) and not DENY.search(k)},
                wheels=spec.get('wheels',{}),editable=[p for p in spec.get('editable',[]) if valid(p)])
    return result

def recipe(spec,key,value):
    if key=='WHEEL':
        if re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.+-]{1,140}\.whl',value) and re.fullmatch('[0-9a-f]{64}',spec['wheels'].get(value,'')):
            return ('COPY '+value+' /opt/myagent-deps/'+value+'\n'
                    'RUN ["python","-I","-m","pip","install","--no-index","--no-deps","--no-cache-dir","/opt/myagent-deps/'+value+'"]')
    elif (KEY.fullmatch(key) and not DENY.search(key) and OPTION.fullmatch(value)
          and isinstance(spec['settings'].get(key),list) and value in spec['settings'][key]):
        return 'ENV '+key+'='+value
    raise ValueError('该设置或依赖不在项目授权范围内。')

def valid(path):
    return bool(re.fullmatch(r'/(app|site)/([a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+\.(py|json)',path)
                and not re.search('secret|token|key|password|auth|credential|cookie',path,re.I))

def edit(path,text,old,new):
    if (not valid(path) or not old or old==new or text.count(old)!=1 or len(old)+len(new)>1400
        or re.search(r'(?i)password|cookie|api.key|secret|credential|bearer|private key|access.token|[\x00-\x08\x0e-\x1f\u202a-\u202e\u2066-\u2069]',text+new)):
        raise ValueError('路径、内容或补丁范围不符合授权要求。')
    updated=text.replace(old,new,1)
    try:
        if path.endswith('.py'):ast.parse(updated)
        else:json.loads(updated)
    except (SyntaxError,ValueError,RecursionError):raise ValueError('补丁语法验证失败。') from None
    return updated

def read_file(name,path,current,inspect,env):
    spec=catalog(current).get(name)
    if not spec or not permits(spec,path):raise ValueError('文件未获授权。')
    live=current(name)
    if inspect(name)[0]!=live['id']:raise ValueError('项目实例已更新。')
    with subprocess.Popen(['docker','cp',live['id']+':'+path,'-'],env=env,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL) as proc:
        try:
            raw=proc.stdout.read(65537)
            if len(raw)>65536:raise ValueError('文件过大。')
            if proc.wait(timeout=8):raise ValueError('文件不可读。')
        finally:
            if proc.poll() is None:proc.kill()
    with tarfile.open(fileobj=io.BytesIO(raw),mode='r:') as archive:
        members=archive.getmembers()
        if len(members)!=1 or not members[0].isfile() or members[0].size>12000:raise ValueError('仅支持小型普通文本文件。')
        text=archive.extractfile(members[0]).read().decode()
    if re.search(r'(?i)password|cookie|api.key|secret|credential|bearer|private key|access.token|[a-z0-9_+/-]{36,}',text):
        raise ValueError('可能含凭据，拒绝读取。')
    return dict(content=text,digest=hashlib.sha256(text.encode()).hexdigest())

def prepare(data,current,inspect,env=None):
    name=data['target']
    spec=catalog(current).get(name)
    if not spec:raise ValueError('项目未登记维护权限。')
    old=current(name)
    if inspect(name)[0]!=old['id']:raise ValueError('目标容器已变化。')
    if data.get('action')=='patch':
        path=data['path']
        doc=read_file(name,path,current,inspect,env)
        if doc['digest']!=data['digest']:raise ValueError('文件已变更，停止申请。')
        before,after=data['before'],data['after']
        edit(path,doc['content'],before,after)
        return dict(action='patch',name=name,repo=old['repo'],bound=old,spec=spec,path=path,
                    before=before,after=after,digest=doc['digest'],sensitive=True,
                    description=f'北京 · {name} · {path}\n原文\n{before}\n替换为\n{after}\n创建新镜像，切换时短暂中断。复查失败尝试回退。仅影响该容器，重新部署可能覆盖。')
    key,value=data['key'],data['value']
    recipe(spec,key,value)
    return dict(action='maintain',name=name,repo=old['repo'],bound=old,spec=spec,key=key,value=value,
        description=f'北京 · {name} · {old["repo"]}\n基于当前镜像离线构建，应用 {key}={value}。'
        '会短暂切换容器，复查 HTTP 和容器，失败时尝试切回上一版。不改宿主机依赖。')

def build(p,tag,env,state,current,inspect=None):
    spec=p['spec']
    if catalog(current).get(p['name'])!=spec:raise ValueError('维护权限已变更。')
    base=p['bound']['image']
    if not re.fullmatch('sha256:[a-f0-9]{64}',base):raise ValueError('未锁定镜像。')
    key,value=p.get('key'),p.get('value')
    with tempfile.TemporaryDirectory(dir=state) as work:
        if p['action']=='patch':
            doc=read_file(p['name'],p['path'],current,inspect,env)
            if doc['digest']!=p['digest']:raise ValueError('审批后文件发生变化。')
            updated=edit(p['path'],doc['content'],p['before'],p['after'])
            target=Path(work)/'patched'
            target.write_text(updated,encoding='utf8')
            target.chmod(0o644)
            body='COPY patched '+p['path']
        else:body=recipe(spec,key,value)
        if key=='WHEEL':
            wheel=ROOT/value
            trusted(wheel)
            data=wheel.read_bytes()
            if hashlib.sha256(data).hexdigest()!=spec['wheels'][value]:raise ValueError('离线包校验失败。')
            (Path(work)/value).write_bytes(data)
        subprocess.run(['docker','build','--network=none','--pull=false','-f','-','-t',tag,work],
            input=('FROM '+base+'\nUSER root\n'+body+'\nUSER 65532:65532\n').encode(),
            env=dict(env,DOCKER_BUILDKIT='0'),check=True,timeout=180,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
