"""One reviewed program per signed decision. Never inherit broker credentials."""
import hashlib
import re
import subprocess
import tempfile
import os
import stat

# Consume the entire program before launching Bash. A child such as Docker
# Compose can otherwise consume later commands from bash -s on shared stdin.
LAUNCH = """
import hashlib, os, sys
program = sys.stdin.buffer.read(12001)
if hashlib.sha256(program).hexdigest() != sys.argv[1]:
    sys.exit(125)
fd = os.memfd_create('reviewed-program', 0)
with os.fdopen(fd,'wb',closefd=False) as output:
    output.write(program)
os.lseek(fd,0,0)
os.dup2(os.open(os.devnull,os.O_RDONLY),0)
os.execv('/bin/bash',['bash','--noprofile','--norc','-euo','pipefail','/proc/self/fd/'+str(fd)])
"""


def snapshot(workspace,name):
    if not re.fullmatch('[a-f0-9]{32}',workspace) or not re.fullmatch('[a-zA-Z0-9_][a-zA-Z0-9._-]{0,99}',name):
        raise ValueError('请使用当前工作区根目录下的脚本文件名')
    try:
        directory=os.open('/var/lib/mydesk-codex/sessions/'+workspace,os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
        try:
            fd=os.open(name,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK,dir_fd=directory)
            try:
                meta=os.fstat(fd)
                if not stat.S_ISREG(meta.st_mode) or meta.st_nlink!=1 or meta.st_uid!=os.fstat(directory).st_uid:
                    raise ValueError('脚本必须是本工作区的普通文件')
                return os.read(fd,12001).decode()
            finally:os.close(fd)
        finally:os.close(directory)
    except (OSError,UnicodeError):
        raise ValueError('无法读取工作区脚本，请检查文件和 UTF-8 编码') from None


def prepare(data):
    if 'file' in data:
        if 'code' in data:raise ValueError('脚本来源重复')
        data=dict(data,code=snapshot(data.get('workspace',''),data['file']))
    fields = {}
    for name, limit in [('goal', 48), ('risk', 60), ('rollback', 400), ('code', 12000 if 'file' in data else 6000)]:
        value = data.get(name)
        if not isinstance(value, str) or not value.strip() or len(value) > limit or any(
                not c.isprintable() and not (name == 'code' and c == '\n') for c in value):
            raise ValueError('脚本字段无效或有不可见字符：' + name)
        if re.search(r'(?i)gh[pousr]_|github_pat_|sk-proj-|BEGIN .*PRIVATE KEY|Bearer\s+\S{8,}', value):
            raise ValueError('不能在脚本中传入凭据')
        fields[name] = value
    code = fields['code']
    if len(code.encode())>12000:raise ValueError('脚本超过 12000 字节，请分阶段提交')
    digest = hashlib.sha256(code.encode()).hexdigest()
    desc = '目标：' + fields['goal'] + '\n影响：' + fields['risk']
    return dict(action='host_script', code=code, digest=digest, description=desc,
                rollback=fields['rollback'],phase=data.get('phase','change'))


def execute(plan, aid):
    script = plan['code'].encode()
    if hashlib.sha256(script).hexdigest() != plan['digest']:
        raise ValueError('脚本摘要变化，已停止')
    argv = ['/usr/bin/systemd-run', '--system', '--quiet', '--pipe', '--wait', '--collect',
            '--unit=mydesk-job-' + aid, '--property=RuntimeMaxSec=300',
            '--property=TimeoutStopSec=10', '--property=KillMode=control-group',
            '--property=MemoryMax=512M', '--property=TasksMax=96', '--property=UMask=0077',
            '--property=LimitCORE=0', '--property=ProtectHome=true',
            '--property=InaccessiblePaths=-/opt/myagent-ops -/opt/myagent -/opt/mydesk/data -/etc/myagent',
            '/usr/bin/env', '-i', 'PATH=/usr/local/bin:/usr/bin:/bin', 'HOME=/root',
            'LANG=C.UTF-8', '/usr/bin/python3','-I','-c',LAUNCH,plan['digest']]
    with tempfile.TemporaryFile() as output:
        try:
            result = subprocess.run(argv, input=script, stdout=output, stderr=subprocess.STDOUT,
                                    timeout=335, env={'PATH':'/usr/bin:/bin'})
        except subprocess.TimeoutExpired:
            raise ValueError('等待执行回执超时，可能部分生效，先检查现场，不得重复执行。') from None
        output.seek(0)
        raw = output.read(8193)
    text = raw[:8192].decode(errors='replace')
    lines = []
    for line in text.splitlines():
        if re.search(r'(?i)token|secret|password|cookie|bearer|authorization|api.key|密码|密钥|BEGIN .*KEY|://[^/ ]+@|[A-Za-z0-9+/=_-]{32,}', line):
            lines.append('[敏感行已隐藏]')
        else:
            lines.append(''.join(c for c in line if c.isprintable()))
    return '退出码 '+str(result.returncode)+'\n'+'\n'.join(lines)[:2800]+('…' if len(raw)>8192 else '')
