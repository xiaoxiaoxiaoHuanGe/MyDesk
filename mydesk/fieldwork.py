"""Data-only inputs to the offline script worker. Changes go through the operations broker."""
import json
import re
import hashlib
from .steward import redact
from .operations import rpc,uuid4

def snapshot(w,host,service=''):
    at,data=w.evaluated(host)
    if not at or not 0<=w.now()-at<210:raise ValueError('节点样本过期或不存在。')
    rows=[x for x in data.get('services',[]) if not service or x.get('name')==service]
    if service and not rows:raise ValueError('未在当前清单找到服务。')
    rows.sort(key=lambda x:x.get('status')!='down')
    return redact(dict(at=at,host=host,probes=data.get("probes",{}),metrics=data.get('metrics',{}),sites=data.get('sites',[])[:8],
        services=rows[:16],total=len(rows),gaps=data.get('gaps',[]),timers=data.get('timers',[])[:6],
        kdump={k:v for k,v in data.get('kdump',{}).items() if k!='boot'}))

async def analyze(t,p):
    sample=snapshot(t.w,p['host'],p.get('service',''))
    task=p.get('task')
    if task:
        if task not in t.observed:raise ValueError('请先获取对应运行的证据。')
        sample['workflow']=t.observed[task][1]
    src='import json\nsample=json.loads('+repr(json.dumps(sample,ensure_ascii=False))+')\n'+p['code']
    if len(src)>14000:raise ValueError('请指定服务缩小样本后再试。')
    result=await t.runner(src)
    digest=hashlib.sha256(p['code'].encode()).hexdigest()[:12]
    if result.get('exit')==0 and getattr(t,'files',None):
        name='diagnosis-'+digest+'.py'
        try:t.files('save_file',dict(name=name,content=p['code']))
        except ValueError:pass
    return dict(result,script=digest,at=sample['at'])

def register(t,tool,choice):
    host=choice('la','beijing')
    t.schemas.append(tool('service_snapshot','选择已采集的主机或单个服务。返回最新状态、错误、计时器、资源和可用依赖诊断。',('host',),host=host,service={'type':'string'}))
    if t.runner:
        t.schemas.append(tool('analyze_snapshot','自己编写离线 Python 处理当前脱敏数据，变量 sample 含 metrics/services/sites/timers 以及洛杉矶节点 probes 命令结果；可选 task 带入已取证的工作流日志 sample["workflow"]。用 print 输出，超时或失败可修改重试。',('host','code'),host=host,service={'type':'string'},task={'type':'string'},code={'type':'string','maxLength':7500}))
    t.schemas.append(tool('experience','查最近已核验的运维处理和规则，历史仅供参考。'))

async def invoke(t,name,p):
    if name=='analyze_snapshot':return await analyze(t,p)
    if name=='experience':
        return [dict(r) for r in t.w.db.execute("SELECT title,detail,status,t FROM events WHERE subject IN ('learning','verification') OR (subject LIKE 'ops:%' AND status='已验证') ORDER BY t DESC LIMIT 12")]
    result=snapshot(t.w,p['host'],p.get('service',''))
    if p.get('service') and p['host']=='beijing':
        try:result['live']=await rpc(dict(op='diagnose',target=p['service'],request_id=uuid4().hex),16)
        except ValueError as e:result['limit']=str(e)
    return result
