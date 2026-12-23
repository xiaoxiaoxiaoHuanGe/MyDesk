"""Task-scoped DNSPod MCP schemas. No credentials or write capabilities enter DSH."""
import json
import re
from . import operations

LABELS={'dns_zones':'查询托管域名','dns_records':'读取解析记录','dns_verify':'核实实际委派和解析',
        'dns_create':'准备新增解析','dns_modify':'准备修改解析','dns_delete':'准备删除解析'}

def schemas(tool,choice,attachment):
    zone=dict(type='string',description='DNSPod 托管根域名')
    host=dict(type='string',description='主机记录，根域为 @，多级主机用完整域名')
    kind=choice('A','AAAA','CNAME','MX','NS','TXT')
    value=dict(type='string',maxLength=1000)
    mx=dict(type='integer',minimum=0,maximum=65535)
    rid=dict(type='integer',minimum=1,maximum=9007199254740991,description='必须先查出唯一的 RecordId，不得猜测')
    args=dict(zone=zone,host=host,type=kind,value=value,mx=mx)
    result=[tool('dns_zones','查询 CAM 授权范围内的域名列表。'),
            tool('dns_records','读取区域完整记录，可按主机、记录类型筛选。完整结果附在报告中。',('zone',),
                 zone=zone,host=host,type=kind,page=dict(type='integer',minimum=1,maximum=2500)),
            tool('dns_verify','检查 DNSPod 实际 NS 委派、权威与递归 DNS。传入主机、类型和预期值核验是否生效。',('zone',),**args)]
    if attachment:return result
    args.update(ttl=dict(type='integer',minimum=1,maximum=604800),line=dict(type='string',maxLength=64))
    result.append(tool('dns_create','申请新增记录并提交手机审批。先查 server_assets 获取默认域名和服务器公网 IP，再查 dns_records 核实冲突。批准后由服务器提交并验证。',('zone','host','type','value'),**args))
    result.append(tool('dns_modify','按记录 ID 准备修改，只提供需要变动的字段。',('zone','id'),id=rid,**args))
    result.append(tool('dns_delete','按唯一 ID 准备删除，含糊或多条时先询问用户。',('zone','id'),id=rid,zone=zone))
    return result

async def invoke(tools,name,params):
    what=name[4:]
    if what in ('create','modify','delete'):
        if tools.untrusted:raise ValueError('外部数据不能授权解析变更。')
        if tools.dns_change or tools.proposal or tools.maintenance or tools.repair_ids or tools.rule:raise ValueError('一次仅处理一条变更')
        if what!='create':
            key=params['zone'].lower().rstrip('.'),params['id']
            if key not in tools.dns_seen:raise ValueError('请先查询并核实记录 ID，再提交草案')
            if tools.dns_seen[key] and str(params['id']) not in tools.q:
                raise ValueError('同名同类型存在多条记录，请用户明确记录 ID')
        tools.dns_change=dict(params,action=what)
        return dict(status='仅生成草案，等待用户在手机确认，不得声称已执行')
    options=dict(params,what=what)
    page=options.pop('page',1)
    key=json.dumps(options,sort_keys=True)
    if key not in tools.dns_cache:
        tools.dns_cache[key]=await operations.rpc(dict(op='dns_read',request_id=tools.turn.get('request_id','query_dns'),query=options),40)
    data=tools.dns_cache[key]
    if what!='records':return data
    rows=data['records']
    if page==1:
        notice='' if data.get('delegated') else '警告：实际委派与 DNSPod 不一致，以下仅是控制台记录。\n'
        full=notice+'\n'.join([f"{data['zone']} · 共 {len(rows)} 条解析记录"]+[
            f"#{r['RecordId']} {r['Name']} {r['Type']} {json.dumps(r['Value'],ensure_ascii=False)}  TTL {r['TTL']}  {r['Line']}  {r['Status']}"+
            (f"  MX {r['MX']}" if r['Type']=='MX' else '') for r in rows])
        tools.report=full[:23500]
        if len(full)>23500:
            import uuid
            label='dns-'+uuid.uuid4().hex[:8]
            tools.report+='\n报告较长，完整内容分卷保存在对话文件 '+label+' 中。'
            if not tools.files or len(full)>750000:raise ValueError('清单过大，请按主机或记录类型分批查询')
            for i in range(0,len(full),30000):
                tools.files('save_file',dict(name=f'{label}-{i//30000+1}.txt',content=full[i:i+30000]))
    shown=[]
    for r in rows[(page-1)*20:page*20]:
        tools.dns_seen[(data['zone'],r['RecordId'])]=sum(x['Name']==r['Name'] and x['Type']==r['Type'] for x in rows)>1
        shown.append(dict(r,Value='仅在本机报告展示' if r['Type']=='TXT' else r['Value']))
    return dict(total=len(rows),actual_ns=data['actual_ns'],delegated=data.get('delegated',False),page=page,records=shown,more=page*20<len(rows))
