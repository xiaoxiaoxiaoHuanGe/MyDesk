"""Publish only a new single-host site after the approved container passes health checks."""
import ipaddress
import os
import re
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

if __package__:
    from .dns_provider import Provider,need,canonical,check_live
else:
    import sys
    sys.path.insert(0,str(Path(__file__).resolve().parent))
    from dns_provider import Provider,need,canonical,check_live

VHOST=Path('/opt/1panel/www/conf.d')
TLS=Path('/opt/1panel/www/myagent-tls')
WEBROOT='/opt/1panel/apps/openresty/openresty/root'
ENV={'PATH':'/usr/bin:/bin:/usr/sbin','HOME':'/opt/myagent-ops/state','LC_ALL':'C.UTF-8'}

def propose(repo,zone):
    label=re.sub('[^a-z0-9]+','-',repo.split('/')[1].lower()).strip('-')[:55].rstrip('-')
    need(label and label not in ('www','mail','smtp','ftp','ns','ns1','ns2','mydesk','admin','api','autodiscover'),
         '仓库名为空或与保留名冲突，请指定一个未使用的子域名')
    return label+'.'+canonical(zone)

def available(domain):
    for file in VHOST.glob('*.conf'):
        content=file.read_text(errors='ignore').lower()
        names=[x for line in re.findall(r'\bserver_name\s+([^;]+);',content) for x in line.split()]
        need(domain not in names and '*.'+domain.split('.',1)[1] not in names,'有同名站点或通配域名，请另选子域名')

def preview(domain,api=None):
    api=api or Provider()
    label,_,zone=domain.partition('.')
    need(re.fullmatch('[a-z0-9][a-z0-9-]{0,54}(?<!-)',label) and zone in api.allowed and canonical(zone)==zone
         and re.fullmatch('[a-z0-9.-]+',zone) and '.' in zone,'只允许配置清单中域名的一级子域名')
    ip=os.getenv('MYAGENT_PUBLIC_IPV4','')
    need(ip,'未设置北京服务器公网 IPv4')
    ip=str(ipaddress.IPv4Address(ip))
    available(domain)
    api.verified_ns(zone)
    rows=api.rows(zone)
    conflicts=[r for r in rows if r['Name'].lower() in (label,'*') and r['Type'] in ('A','AAAA','CNAME','NS','HTTPS','SVCB')]
    need(not conflicts,'同名、通配解析或子域委派已存在，拒绝自动接管。请使用空闲的子域名')
    ttl=max(600,int(api.info(zone).get('TTL') or 0))
    change=api.prepare(dict(action='create',zone=zone,host=label,type='A',value=ip,ttl=ttl))
    need(not change.get('bound'),'该子域已有记录，请改用空闲子域名')
    return dict(zone=zone,domain=domain,change=change,ip=ip)

def run(*cmd,seconds=30):
    result=subprocess.run(cmd,env=ENV,stdin=subprocess.DEVNULL,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=seconds)
    need(result.returncode==0,'执行失败：'+Path(cmd[0]).name)

def reload_web():
    run('docker','exec','openresty','nginx','-t')
    run('docker','exec','openresty','nginx','-s','reload')
    time.sleep(1)

def await_dns(site,ns):
    for attempt in range(9):
        result=check_live(site['domain'],'A',site['ip'],ns)
        if result['verified'] and result['values']==[site['ip']]:return
        if attempt!=8:time.sleep(7)
    raise ValueError('权威或递归解析尚未匹配，未申请证书')

def issue(domain):
    lineage='myagent-'+domain
    run('certbot','certonly','--non-interactive','--webroot','-w',WEBROOT,'--cert-name',lineage,
        '--keep-until-expiring','--no-directory-hooks','-d',domain,seconds=145)
    install_cert(Path('/etc/letsencrypt/live')/lineage,domain)

def install_cert(src,domain):
    need(re.fullmatch(r'[a-z0-9][a-z0-9.-]+',domain) and '..' not in domain,'证书名称无效')
    target=TLS/domain
    need(target.resolve()==target,'证书路径异常')
    target.mkdir(mode=0o700,exist_ok=True)
    run('openssl','x509','-in',str(src/'fullchain.pem'),'-checkend','86400','-noout')
    for name in ('fullchain.pem','privkey.pem'):
        with tempfile.NamedTemporaryFile(dir=target,delete=False) as temp:
            with (src/name).open('rb') as reader:shutil.copyfileobj(reader,temp)
        Path(temp.name).replace(target/name)

def http_block(domain,online):
    route='return 301 https://$host$request_uri;' if online else 'return 503;'
    return ('server {\n listen 80;\n server_name '+domain+';\n'
            ' location ^~ /.well-known/acme-challenge/ { root /usr/share/nginx/html; }\n'
            ' location / { '+route+' }\n}\n')

def undo(site,api,rid):
    label=site['domain'].split('.')[0]
    rows=[r for r in api.rows(site['zone']) if r['RecordId']==rid]
    if not rows:return
    row=rows[0]
    need((row['Name'],row['Type'],row['Value'],row['Line'],row['TTL'],row['Status'])==
         (label,'A',site['ip'],'默认',site['change']['new']['TTL'],'ENABLE'),'记录已变化，保留并转人工核对')
    deletion=api.prepare(dict(action='delete',zone=site['zone'],id=rid))
    need(deletion['old']==row,'记录已变化，未执行回退')
    need(api.apply(deletion)['confirmed'],'DNS 回退结果待核实')

def publish(site,port,config,api=None):
    api=api or Provider()
    domain=site['domain']
    available(domain)
    ns=api.verified_ns(site['zone'])
    now=api.rows(site['zone'])
    need(not any(r['Name'] in ('*',domain.split('.')[0]) and r['Type'] in ('AAAA','CNAME','A','NS','HTTPS','SVCB')
                 for r in now),'审批后解析发生变化，未接管')
    with config.open('x') as f:f.write(http_block(domain,False))
    rid=None
    try:
        reload_web()
        ack=api.apply(site['change'])
        rid=ack['id']
        need(ack['confirmed'],'API 已受理但回读未确认')
        await_dns(site,ns)
        issue(domain)
        cert='/www/myagent-tls/'+domain+'/'
        body=http_block(domain,True)+('server {\n listen 443 ssl;\n server_name '+domain+';\n'
            ' ssl_certificate '+cert+'fullchain.pem;\n ssl_certificate_key '+cert+'privkey.pem;\n'
            ' location / { proxy_pass http://127.0.0.1:'+str(port)+'; proxy_set_header Host $host; proxy_set_header X-Forwarded-Proto https; }\n}\n')
        tmp=config.with_suffix('.pending')
        tmp.write_text(body)
        tmp.replace(config)
        reload_web()
        run('curl','-fsS','--max-time','10','--resolve',domain+':443:127.0.0.1','-o','/dev/null','https://'+domain+'/')
        run('curl','-fsS','--max-time','12','-o','/dev/null','https://'+domain+'/')
        return rid
    except Exception as err:
        errors=[]
        config.unlink(missing_ok=True)
        try:reload_web()
        except Exception:errors.append('站点配置回退待核实')
        if rid:
            try:undo(site,api,rid)
            except Exception:errors.append('新建 A 记录回退待核实，记录 ID '+str(rid))
        reason=str(err) if type(err)==ValueError else '发布超时或证书不可用'
        raise ValueError('HTTPS 未发布。'+reason+'。'+('，'.join(errors) or ('已撤回新站点和本次 A 记录。' if rid else '请核对 DNSPod 当前状态。'))) from None

if __name__=='__main__':
    src=Path(os.environ['RENEWED_LINEAGE'])
    if src.parent==Path('/etc/letsencrypt/live') and src.name.startswith('myagent-'):
        domain=src.name[8:]
        if (TLS/domain).is_dir():
            install_cert(src,domain)
            reload_web()
