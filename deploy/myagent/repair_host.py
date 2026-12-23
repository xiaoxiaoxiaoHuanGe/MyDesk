"""Bounded diagnosis and recovery for Ubuntu login news."""
import hashlib
import os
from pathlib import Path
import re
import stat
import subprocess

SCRIPT=Path('/etc/update-motd.d/50-motd-news')
UNIT='motd-news.service'
UNITS=('cron.service',UNIT,'systemd-timesyncd.service')
ERRORS={'权限不足':'permission denied|203/exec','磁盘不足':'no space left','超时':'timed out|timeout',
        '依赖失败':'dependency failed','内存不足':'out of memory|oom-kill','文件缺失':'no such file',
        '连接失败':'connection refused|network is unreachable','解析失败':'name resolution'}

def unit(run,name):
    raw=run('systemctl','show','-p','Result,ActiveState,ExecMainStatus,Requires,DropInPaths,FragmentPath,Type',name)
    return dict(l.split('=',1) for l in raw.splitlines() if '=' in l)

def news(run,fd):
    state=unit(run,UNIT)
    if not (state.get('ActiveState')=='failed' and state.get('ExecMainStatus')=='203'
            and state.get('Type')=='oneshot' and state.get('DropInPaths')==''
            and state.get('FragmentPath')=='/usr/lib/systemd/system/motd-news.service'):
        raise ValueError('登录新闻单元状态或配置已变化，未执行。')
    s=os.fstat(fd)
    if not (stat.S_ISREG(s.st_mode) and s.st_uid==0 and s.st_gid==0 and s.st_nlink==1
            and stat.S_IMODE(s.st_mode)==0o644 and 0<s.st_size<65536):
        raise ValueError('脚本类型、权限或归属不符合条件，未改动。')
    data=os.read(fd,65536)
    digest=hashlib.md5(data,usedforsecurity=False).hexdigest()
    records=run('dpkg-query','-W','-f=$'+'{Conffiles}','base-files')
    if not any(x.split()==[str(SCRIPT),digest] for x in records.splitlines()):
        raise ValueError('脚本与系统包校验值不一致，停止操作。')
    return [s.st_dev,s.st_ino,s.st_ctime_ns,hashlib.sha256(data).hexdigest()]

def script():
    return os.fdopen(os.open(SCRIPT,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK),'rb')

def proposal(run):
    with script() as f:bound=news(run,f.fileno())
    return dict(action='motd',target=UNIT,bound=bound,description=
        '北京 · motd-news.service 退出码 203/EXEC。登录新闻脚本内容与已安装的 base-files 包一致，但缺执行权限。\n'
        '将 /etc/update-motd.d/50-motd-news 从 0644 恢复为 0755，单独重试并核验退出码。'
        '可能访问系统新闻源，不重启主机。验证失败将尝试恢复原权限。')

def execute(run,bound):
    with script() as f:
        fd=f.fileno()
        if news(run,fd)!=bound:raise ValueError('脚本发生变化，原审批失效。')
        os.fchmod(fd,0o755)
        try:
            run('systemctl','restart',UNIT,timeout=60)
            after=unit(run,UNIT)
            if (after['Result']!='success' or after['ExecMainStatus']!='0'
                    or after['ActiveState']!='inactive' or not os.path.samestat(os.fstat(fd),SCRIPT.lstat())
                    or stat.S_IMODE(os.fstat(fd).st_mode)!=0o755):raise ValueError()
        except Exception:
            os.fchmod(fd,0o644)
            raise ValueError('新闻更新未通过复查，已恢复 0644，保留告警。') from None
    return '登录新闻脚本权限已恢复为 0755，单次任务已正常结束，退出码 0。'

def inspect(run,name):
    s=unit(run,name)
    result=[s.get('ActiveState','未知'),'退出码 '+s.get('ExecMainStatus','未知'),s.get('Result','')]
    deps=[v for v in s.get('Requires','').split() if re.fullmatch('[a-zA-Z0-9_.@-]+',v)][:10]
    if deps:
        dep=run('systemctl','show','-p','Id,ActiveState','--',*deps)
        result.append('依赖 %d 项，其中失败 %d 项'%(len(deps),dep.count('ActiveState=failed')))
    try:
        log=run('journalctl','-b','--no-pager','-o','cat','-u',name,'-n','50',timeout=6)[:50000].lower()
        result.extend(label for label,expr in ERRORS.items() if re.search(expr,log))
    except (subprocess.SubprocessError,OSError):result.append('日志暂不可用')
    ok=name in UNITS and s.get('ActiveState')=='failed'
    if name==UNIT and s.get('ExecMainStatus')=='203':
        try:
            proposal(run)
            result.append('系统包内容一致，脚本 0644 缺少执行权限，可恢复 0755 后重试')
        except ValueError as exc:
            result.append(str(exc))
            ok=False
    return dict(summary='，'.join(result),repair=ok)
