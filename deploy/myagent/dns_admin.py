#!/usr/bin/python3 -I
"""Root-only DNSPod credential provisioning. Never accept secrets in argv."""
from pathlib import Path
import getpass
import ipaddress
import os
import re
import secrets
import subprocess
import sys
import tempfile
sys.path.insert(0,'/opt/myagent-ops')
from dns_provider import Provider,canonical,need,delegation

FILE=Path('/etc/myagent/dnspod.env')
KEYS=('TENCENTCLOUD_SECRET_ID','TENCENTCLOUD_SECRET_KEY','MYAGENT_CAM_UIN','MYAGENT_DNS_ZONES','MYAGENT_SITE_ZONE','MYAGENT_PUBLIC_IPV4')

def read():
    if not FILE.exists():return
    for row in FILE.read_text().splitlines():
        k,_,v=row.partition('=')
        if k in KEYS:os.environ[k]=v

def check():
    service=Provider()
    zones=service.zones()
    print('已通过 CAM 子用户身份核验，授权域名数',len(zones))
    for name in sorted(service.allowed):
        info=service.info(name)
        print(name,'域名 ID',info['DomainId'],'记录数',len(service.rows(name)))
        print('权威委派',', '.join(service.verified_ns(name)))
    return service

def configure():
    need(sys.stdin.isatty(),'请从 SSH 交互式终端执行。')
    sid=getpass.getpass('CAM SecretId（隐藏输入） ')
    key=getpass.getpass('CAM SecretKey（隐藏输入） ')
    need(all(re.fullmatch(r'[A-Za-z0-9._+/=-]{12,200}',v) for v in [sid,key]),'格式无效，未保存')
    uid=input('CAM 子用户 UIN（数字） ').strip()
    need(re.fullmatch('[0-9]{5,30}',uid),'子用户 UIN 无效')
    zones=[canonical(x) for x in (input('授权根域名，英文逗号分隔，首项作为默认域名（必填） ').strip()).split(',')]
    need(all('.' in z and re.fullmatch('[a-z0-9.-]+',z) for z in zones),'域名不合法')
    ip=ipaddress.IPv4Address(input('新项目公网 IPv4（必填） ').strip())
    need(ip.is_global,'请输入有效公网地址')
    data=dict(zip(KEYS,(sid,key,uid,','.join(zones),zones[0],str(ip))))
    os.environ.update(data)
    check()
    if input('仅保存配置并重启运维执行器，输入 YES 确认 ')!='YES':return
    with tempfile.NamedTemporaryFile(mode='w',dir=FILE.parent,delete=False) as f:
        os.fchmod(f.fileno(),0o600)
        for k,v in data.items():f.write(k+'='+v+'\n')
        f.flush()
        os.fsync(f.fileno())
    Path(f.name).replace(FILE)
    subprocess.run(['/usr/bin/systemctl','restart','myagent-ops.service'],check=True,env={'PATH':'/usr/bin:/bin'})
    print('已保存。未修改 DNS 记录。')

def test():
    api=check()
    zone=os.environ['MYAGENT_SITE_ZONE']
    name='myagent-test-'+secrets.token_hex(6)
    ttl=max(int(api.info(zone).get('TTL') or 0),600)
    need(not any(r['Name']==name for r in api.rows(zone)),'名称冲突')
    print('临时 TXT',name+'.'+zone,'TTL',ttl,'值 MyAgent-Test-1 将改为 MyAgent-Test-2')
    if input('确认仅创建与修改这条测试记录？输入 YES ')!='YES':return
    r=api.apply(api.prepare(dict(action='create',zone=zone,host=name,type='TXT',value='MyAgent-Test-1',ttl=ttl)))
    rid=r['id']
    print('ID',rid,r['detail'])
    need(r['confirmed'],'回读暂未确认，请手动核查以上 ID')
    change=api.prepare(dict(action='modify',zone=zone,id=rid,value='MyAgent-Test-2'))
    need(change['old']['Name']==name and change['old']['Value']=='MyAgent-Test-1','记录变化，已停止')
    print(api.apply(change)['detail'])
    drop=api.prepare(dict(action='delete',zone=zone,id=rid))
    need(drop['old']['Name']==name and drop['old']['Value']=='MyAgent-Test-2' and drop['old']['Type']=='TXT','记录变化，已停止')
    print(drop['description'])
    if input('确认删除上述测试记录？输入 DELETE ')=='DELETE':
        r=api.apply(drop)
        print('删除回读',r['confirmed'],r['detail'])
    else:print('保留测试记录',rid)

if __name__=='__main__':
    os.umask(0o077)
    if os.geteuid()!=0:raise SystemExit('请使用 sudo。')
    try:
        read()
        if sys.argv[1:]==['configure']:configure()
        elif sys.argv[1:]==['test']:test()
        elif sys.argv[1:]==['check']:check()
        else:raise SystemExit('myagent-dnspod configure | check | test')
    except ValueError as err:raise SystemExit(str(err) if type(err)==ValueError else '参数无效') from None
    except (Exception,KeyboardInterrupt):raise SystemExit('操作中断，请核查状态，不自动重试。') from None
