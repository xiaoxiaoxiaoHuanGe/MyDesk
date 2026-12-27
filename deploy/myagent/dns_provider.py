"""DNSPod API 3.0 adapter inside the existing host broker, never the model runtime."""
import ipaddress
import json
import os
import re
import sys
import time
from pathlib import Path

DEPS=Path('/opt/myagent-ops/dns-deps')
if DEPS.is_dir():sys.path.insert(0,str(DEPS))
TYPES=('A','AAAA','CNAME','MX','NS','TXT')
LABEL=re.compile(r'[a-z0-9_](?:[a-z0-9_-]{0,61}[a-z0-9_])?')
CRITICAL={'NS','MX'}

def need(ok,msg):
    if not ok:raise ValueError(msg)

def canonical(value):
    need(isinstance(value,str) and 0<len(value)<=254,'域名无效')
    try:name=value.strip().rstrip('.').encode('idna').decode().lower()
    except UnicodeError:raise ValueError('域名编码无效') from None
    need(len(name)<=253 and all(LABEL.fullmatch(s) for s in name.split('.')),'域名或主机名无效')
    return name

def relative(host,zone):
    if host in ('@','*'):return host
    h=canonical(host)
    if h==zone:return '@'
    if h.endswith('.'+zone):return h[:-len(zone)-1]
    need('.' not in h,'多级主机请填写含域名的完整地址')
    return h

def fqdn(row,zone):
    return zone if row['Name']=='@' else row['Name']+'.'+zone

def check_identity(identity):
    account=identity.get('AccountId')
    user=identity.get('UserId')
    need(identity.get('Type')=='CAMUser' and account and user and str(account)!=str(user)
         and str(identity.get('PrincipalId') or user)!=str(account),'拒绝主账号或无法确认的身份，只允许 CAM 子用户')
    expected=os.getenv('MYAGENT_CAM_UIN')
    need(not expected or str(user)==expected,'CAM 身份与指定子用户不匹配')

class Tencent:
    def __init__(self):
        sid=os.getenv('TENCENTCLOUD_SECRET_ID')
        key=os.getenv('TENCENTCLOUD_SECRET_KEY')
        need(sid and key,'尚未配置腾讯云 CAM 子用户，请在北京服务器运行 myagent-dnspod configure')
        from tencentcloud.common.credential import Credential
        from tencentcloud.common.profile.client_profile import ClientProfile
        from tencentcloud.sts.v20180813 import sts_client,models
        from tencentcloud.dnspod.v20210323 import dnspod_client,models as dns_models
        self.models=dns_models
        cred=Credential(sid,key,os.getenv('TENCENTCLOUD_SESSION_TOKEN'))
        def profile(host):
            p=ClientProfile()
            p.httpProfile.reqTimeout=10
            p.httpProfile.endpoint=host
            p.retryer=None
            return p
        # STS requires X-TC-Region even though the DNSPod calls are global.
        sts=sts_client.StsClient(cred,'ap-beijing',profile('sts.tencentcloudapi.com'))
        check_identity(self.call(sts,models,'GetCallerIdentity',{}))
        self.client=dnspod_client.DnspodClient(cred,'',profile('dnspod.tencentcloudapi.com'))

    def call(self,client,models,name,data):
        try:
            req=getattr(models,name+'Request')()
            req.from_json_string(json.dumps(data))
            result=getattr(client,name)(req)
            return json.loads(result.to_json_string())
        except Exception as err:
            code=str(getattr(err,'code',''))
            if not re.fullmatch(r'[A-Za-z][A-Za-z0-9.]{1,80}',code):code='ConnectionError'
            if name=='GetCallerIdentity':
                tip=('身份核验参数异常，请检查 STS 地域和请求配置' if 'Parameter' in code or 'Region' in code
                     else '请检查 CAM 子用户密钥和服务器时间' if 'Auth' in code
                     else '请检查服务器到腾讯云 STS 的连接和身份核验配置')
            else:
                tip=('检查子用户授权范围' if 'Unauthorized' in code else '检查密钥、权限和服务器时间' if 'Auth' in code
                     else '检查记录冲突、字段和套餐限制' if 'Parameter' in code else '请重新查询当前状态')
            if name in ('CreateRecord','ModifyRecord','DeleteRecord'):tip+='。未自动重试，先核实记录再操作'
            raise ValueError(f'腾讯云 {name} 失败（{code}），{tip}') from None

    def __call__(self,operation,**kwargs):
        return self.call(self.client,self.models,operation,kwargs)

def query_at(server,name,kind):
    import dns.message,dns.query,dns.flags,dns.rdatatype,dns.rcode,dns.resolver
    resolver=dns.resolver.Resolver()
    resolver.lifetime=4
    addr=next(str(a) for a in resolver.resolve(server+'.','A') if ipaddress.ip_address(str(a)).is_global)
    msg=dns.message.make_query(name+'.',kind)
    msg.flags &= ~dns.flags.RD
    resp=dns.query.udp(msg,addr,timeout=3)
    if resp.flags & dns.flags.TC:resp=dns.query.tcp(msg,addr,timeout=3)
    if resp.rcode() not in (dns.rcode.NOERROR,dns.rcode.NXDOMAIN):raise ValueError('权威查询失败')
    return resp

def parent_answer(server,zone):
    import dns.rdatatype
    resp=query_at(server,zone,'NS')
    return sorted({str(r).rstrip('.').lower() for rr in list(resp.authority)+list(resp.answer)
                   if rr.rdtype==dns.rdatatype.NS and str(rr.name).lower().rstrip('.')==zone for r in rr})

def parent_consensus(zone,parents):
    from concurrent.futures import ThreadPoolExecutor
    def ask(server):
        try:return frozenset(parent_answer(server,zone))
        except Exception:return frozenset()
    with ThreadPoolExecutor(max_workers=8) as pool:
        replies={ns for ns in pool.map(ask,parents[:8]) if ns}
    need(replies,'无法核实父域实际委派，请检查 DNS 服务器，未判定生效')
    need(len(replies)==1,'父域服务器的委派回答不一致，暂停写入并等待同步')
    return sorted(replies.pop())

def delegation(zone):
    import dns.resolver
    try:
        resolver=dns.resolver.Resolver()
        resolver.lifetime=4
        parent=zone.split('.',1)[1]
        parents=[str(ns).rstrip('.') for ns in resolver.resolve(parent+'.','NS')]
    except Exception:raise ValueError('无法获取父域 NS，未判定生效') from None
    return parent_consensus(zone,parents)

def normalize(typ,value):
    if typ in ('NS','CNAME','MX'):return value.lower().rstrip('.')
    if typ in ('A','AAAA'):return str(ipaddress.ip_address(value))
    return value

def answers(rrs,name,kind):
    import dns.rdatatype
    found=[]
    for rr in rrs:
        if str(rr.name).lower().rstrip('.')!=name or dns.rdatatype.to_text(rr.rdtype)!=kind:continue
        for r in rr:
            val=b''.join(r.strings).decode() if kind=='TXT' else str(r)
            found.append(normalize(kind,val))
    return found

def check_live(name,kind,expected,servers,deleted=False):
    import dns.flags,dns.resolver
    counts=[]
    for ns in servers:
        try:
            reply=query_at(ns,name,kind)
            if not reply.flags & dns.flags.AA:continue
            counts.append(answers(reply.answer,name,kind))
        except Exception:continue
    try:
        system=dns.resolver.Resolver()
        system.lifetime=4
        try:cached=answers(system.resolve(name+'.',kind).response.answer,name,kind)
        except (dns.resolver.NoAnswer,dns.resolver.NXDOMAIN):cached=[]
    except Exception:cached=None
    def ok(v):return v is not None and ((expected not in v) if deleted else (expected in v if expected is not None else bool(v)))
    passed=len(counts)==len(servers)>0 and all(ok(x) for x in counts)
    good=passed and ok(cached)
    return dict(verified=good,authoritative=passed,recursive=ok(cached),detail=(
        '权威与本机递归解析均符合预期' if good else '权威已更新，递归缓存待刷新' if passed else '权威解析未全部匹配或暂不可验证'),
        values=sorted(set(v for row in counts for v in row)))

def cleanrow(r):
    return {k:r.get(k) for k in ('RecordId','Name','Type','Value','TTL','Line','LineId','MX','Status','Weight','DefaultNS','Remark')}

def describe(zone,r):
    value=json.dumps(r['Value'],ensure_ascii=False)
    return f"{fqdn(r,zone)}  {r['Type']}  {value}  TTL {r['TTL']}  线路 {r['Line']}"+(
        f"  优先级 {r['MX']}" if r['Type']=='MX' else '')+(f"  记录 ID {r['RecordId']}" if r.get('RecordId') else '')

def expected(row):
    typ=row['Type']
    v=normalize(typ,row['Value'])
    return f"{row['MX']} {v}" if typ=='MX' else v

class Provider:
    def __init__(self,api=None,zones=None):
        self._api=api
        self.allowed={canonical(z) for z in (zones if zones is not None else os.getenv('MYAGENT_DNS_ZONES','').split(',')) if z.strip()}

    def api(self,name,**params):
        if self._api is None:self._api=Tencent()
        return self._api(name,**params)

    def pages(self,action,key,count,*,deadline=None,**args):
        out=[]
        seen=set()
        previous_total=None
        while len(out)<50000:
            if deadline is not None:need(time.monotonic()<deadline,'读取解析记录超时')
            v=self.api(action,Offset=len(out),Limit=100,**args)
            rows=v.get(key)
            if rows is None:rows=[]
            total=v[count[0]][count[1]]
            if deadline is not None:
                need(isinstance(rows,list) and type(total)==int and len(out)+len(rows)<=total
                     and (previous_total is None or total==previous_total),
                     '分页期间记录数已变化，请重新查询')
                previous_total=total
            else:
                rows=rows or []
                total=int(total)
            need(rows or len(out)>=total,'分页数据不完整，已停止')
            for row in rows:
                uid=row.get('RecordId',row.get('DomainId'))
                need(uid and uid not in seen,'记录列表已变化，请重新查询')
                seen.add(uid)
            out.extend(rows)
            if len(out)>=total:return out
        raise ValueError('记录数量超出本次安全读取上限')

    def zones(self):
        rows=self.pages('DescribeDomainList','DomainList',('DomainCountInfo','DomainTotal'),Type='ALL')
        return [dict(name=x['Name'],id=x['DomainId'],status=x.get('Status')) for x in rows if canonical(x['Name']) in self.allowed]

    def info(self,zone):
        need(zone in self.allowed,'域名未列入服务器授权清单')
        return self.api('DescribeDomain',Domain=zone)['DomainInfo']

    def rows(self,zone,*,deadline=None):
        need(zone in self.allowed,'域名未列入服务器授权清单')
        return [cleanrow(x) for x in self.pages('DescribeRecordList','RecordList',('RecordCountInfo','TotalCount'),
                                               deadline=deadline,Domain=zone,ErrorOnEmpty='no')]

    def verified_ns(self,zone):
        assigned={n.lower().rstrip('.') for n in self.info(zone)['DnspodNsList']}
        actual=delegation(zone)
        need(assigned and set(actual)==assigned,'实际委派与 DNSPod 分配的 NS 不一致，修改不会按预期生效，已暂停写入')
        return actual

    def prepare(self,params):
        op=params['action']
        need(op in ('create','modify','delete'),'未授权的 DNS 操作')
        zone=canonical(params['zone'])
        ns=self.verified_ns(zone)
        rows=self.rows(zone)
        old=None
        if op!='create':
            old=next((x for x in rows if x['RecordId']==params.get('id')),None)
            need(old,'指定记录 ID 不存在，请重新查询')
            need(not old.get('DefaultNS') and not (old['Type']=='NS' and old['Name']=='@'),'默认权威 NS 受保护')
        host=relative(params['host'],zone) if 'host' in params else (old or {}).get('Name')
        need(host,'请指定主机记录')
        nxt=None
        if op!='delete':
            kind=params.get('type',(old or {}).get('Type'))
            need(kind in TYPES,'仅支持 A、AAAA、CNAME、TXT、NS、MX')
            v=params.get('value',(old or {}).get('Value'))
            need(isinstance(v,str) and 0<len(v)<=1000 and not any(ord(c)<32 for c in v),'请提供有效记录值')
            if kind in ('A','AAAA'):
                try:ip=ipaddress.ip_address(v)
                except ValueError:raise ValueError('IP 地址无效') from None
                need(ip.version==(4 if kind=='A' else 6) and '%' not in v,'IP 版本不匹配')
                v=str(ip)
            elif kind!='TXT':
                v=canonical(v)
                need('.' in v and (kind!='CNAME' or v!=fqdn({'Name':host},zone)),'目标域名无效或自引用')
                need(kind!='NS' or host!='@','默认 NS 不能在这里变更')
            ttl=params.get('ttl',(old or {}).get('TTL',600))
            need(type(ttl)==int and 1<=ttl<=604800,'TTL 范围为 1–604800 秒，最低值依套餐而定')
            mx=params.get('mx',old['MX'] if old and old['Type']=='MX' else None) if kind=='MX' else None
            if kind=='MX':need(type(mx)==int and 0<=mx<=65535,'MX 必须提供 0–65535 的优先级')
            line=params.get('line',(old or {}).get('Line','默认'))
            need(isinstance(line,str) and 0<len(line)<=64 and line.isprintable(),'线路名称无效')
            nxt=dict(Name=host,Type=kind,Value=v,TTL=ttl,Line=line,MX=mx)
            for r in rows:
                if r['Name']!=host or (old and old['RecordId']==r['RecordId']):continue
                need('CNAME' not in (kind,r['Type']),'存在同名记录，无法安全添加或修改 CNAME')
                if r['Type']==kind and r['Line']==line:
                    need(normalize(kind,r['Value'])!=v,'这条记录已存在，未重复提交')
            if old:need(any(nxt[k]!=old[k] for k in ('Name','Type','TTL','Line')) or expected(nxt)!=expected(old),'记录未变化')
        names={x['Name'] for x in (old,nxt) if x}
        bound=sorted([r for r in rows if r['Name'] in names],key=lambda x:x['RecordId'])
        critical=any(r and (r['Type'] in CRITICAL or r['Name'] in ('@','*') or r['Name'].startswith(('_dmarc','_acme-challenge','_domainkey'))) for r in (old,nxt))
        info='DNSPod · '+{'create':'新增','modify':'修改','delete':'删除'}[op]
        if old:info+='\n原记录  '+describe(zone,old)
        if nxt:info+='\n新记录  '+describe(zone,nxt)
        if len(bound)>(1 if old else 0):info+='\n另有同名记录，请核对线路和目标。'
        return dict(zone=zone,op=op,ns=ns,old=old,new=nxt,bound=bound,description=info,sensitive=critical)

    def apply(self,p):
        zone=p['zone']
        need(set(self.verified_ns(zone))==set(p['ns']),'委派已变化')
        old,nxt=p['old'],p['new']
        names={x['Name'] for x in (old,nxt) if x}
        now=sorted([r for r in self.rows(zone) if r['Name'] in names],key=lambda x:x['RecordId'])
        need(now==p['bound'],'审批后同名记录发生变化，未执行，请重新核对')
        kw=dict(Domain=zone)
        if old:kw['RecordId']=old['RecordId']
        if nxt:
            kw.update(SubDomain=nxt['Name'],RecordType=nxt['Type'],RecordLine=nxt['Line'],Value=nxt['Value'],TTL=nxt['TTL'])
            if nxt['Type']=='MX':kw['MX']=nxt['MX']
            if old:
                for k in ('Status','Weight','Remark'):
                    if old.get(k) is not None:kw[k]=old[k]
        op={'create':'CreateRecord','modify':'ModifyRecord','delete':'DeleteRecord'}[p['op']]
        receipt=self.api(op,**kw)
        rid=(old or receipt)['RecordId']
        row=nxt or old
        result=dict(id=rid,zone=zone,op=p['op'],confirmed=False,verified=False,detail='API 已受理，回读待核实')
        try:
            after=next((r for r in self.rows(zone) if r['RecordId']==rid),None)
            if nxt:
                result['confirmed']=bool(after and all(after[k]==nxt[k] for k in ('Name','Line','TTL','Type')) and expected(after)==expected(nxt))
            else:result['confirmed']=after is None
            if result['confirmed']:
                result.update(check_live(fqdn(row,zone),row['Type'],expected(row),p['ns'],not nxt))
        except Exception:pass
        return result

    def missing_records(self,records):
        need(isinstance(records,dict) and 0<len(records)<=10,'待核对的域名数量无效')
        deadline=time.monotonic()+8
        missing={}
        for zone,ids in records.items():
            need(isinstance(ids,list) and 0<len(ids)<=10 and all(type(rid)==int and rid>0 for rid in ids),
                 '待核对的记录 ID 无效')
            try:
                present={row['RecordId'] for row in self.rows(canonical(zone),deadline=deadline)}
                need(all(type(rid)==int and rid>0 for rid in present),'记录 ID 无效')
            except (ValueError,KeyError,TypeError):
                continue
            missing[zone]=[rid for rid in ids if rid not in present]
        return missing

    def read(self,data):
        what=data['what']
        if what=='zones':return {'zones':self.zones()}
        zone=canonical(data['zone'])
        need(zone in self.allowed,'域名不在授权范围')
        actual=delegation(zone)
        if what=='records':
            rows=self.rows(zone)
            if 'host' in data:
                label=relative(data['host'],zone)
                rows=[x for x in rows if x['Name']==label]
            if data.get('type'):rows=[x for x in rows if x['Type']==data['type']]
            fields=('RecordId','Name','Type','Value','Line','MX','TTL','Status')
            assigned=self.info(zone)['DnspodNsList'] or []
            match=bool(assigned) and set(actual)=={n.lower().rstrip('.') for n in assigned}
            return dict(zone=zone,actual_ns=actual,delegated=match,records=[{k:r[k] for k in fields} for r in rows])
        need(what=='verify','不支持的查询')
        try:
            assigned=self.info(zone)['DnspodNsList']
            match=set(actual)=={n.lower().rstrip('.') for n in assigned}
            message='DNSPod 委派一致' if match else '实际委派与 DNSPod 不一致，不能认为已生效'
        except ValueError as err:
            match=False
            message='未核对账户分配的 NS。'+str(err)
        out=dict(actual_ns=actual,delegated=match,notice=message)
        if 'host' in data:
            typ=data.get('type','A')
            need(typ in TYPES,'记录类型无效')
            name=fqdn(dict(Name=relative(data['host'],zone)),zone)
            val=data.get('value')
            if val is not None:val=normalize(typ,val)
            if typ=='MX' and val and 'mx' in data:val=str(data['mx'])+' '+val
            out.update(check_live(name,typ,val,actual))
            if not match:out['verified']=False
        return out
