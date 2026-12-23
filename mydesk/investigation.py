"""Per-binding evidence. A log can never authorize dispatch or change a GitHub result."""
import asyncio
import re
from .github_checkins import CheckinGitHub,task_binding,bound_run,log_lines

DENY=re.compile(r'(?i)://|@|token|bearer|credential|password|authorization|secret|cookie|session|private|[a-z0-9_+/=-]{22,}|\d{8,}|密钥|密码|验证码|扫码|手机号|登录|api.key|环境变量')
SIGNAL=re.compile(r'签到|领取|已签|打卡|已完成|同步|失败|成功|异常|超时|已处理|错误|已提交|已更新|备份|已发送|check.in|success|failed|error|completed',re.I)
BAD=re.compile('失败|未完成|未签|未成功|无法|异常|错误|超时|过期|未执行|未登录|未领取|模拟|测试|跳过|failed|error|dry.run|not |timeout',re.I)
POS=re.compile('成功|已签|已完成|完成|已领取|已发送|已提交|已更新|succeeded|completed|success',re.I)

def can_write(w):
    return w.get('mode','observe') in ('managed','manual') and not w.cfg['paused'] and not (w.path/'PAUSE').exists()

def excerpts(lines):
    rows=[]
    for line in lines:
        if not SIGNAL.search(line) or DENY.search(line) or len(line)>200:continue
        if line.startswith(('##','Run ','echo ','+ ','::')):continue
        rows.append(line)
    return rows[-36:]

def match(data,marker,secondary=''):
    if (not data.get('complete') or data.get('adapter')!='workflow' or data.get('conclusion')!='success'
        or not 4<=len(marker)<=48 or not POS.search(marker) or BAD.search(marker) or DENY.search(marker)):return False
    lines=data['lines']
    if secondary and (not 5<=len(secondary)<=64 or not BAD.search(secondary) or DENY.search(secondary)
                      or re.search('签到|打卡|登录|同步|备份|领取|认证|提交|上传',secondary)):return False
    for line in lines:
        if not BAD.search(line):continue
        if not secondary or secondary not in line or marker in line:return False
        if BAD.search(line.replace(secondary,'',1)) or re.search('签到失败|未签到|打卡失败|同步失败|备份失败|领取失败',line):return False
        if not re.search('不影响|无影响|non.?fatal|optional',line,re.I):return False
    accounts=set(re.findall(r'账号\s*\d+','\n'.join(lines)))
    return len(accounts)<=1 and any(marker in x and not re.search('未|并非|没有|取消|否|如果|否则|说明|示例|预期|规则|期望|不代表',x.split(marker)[0][-10:]) for x in lines)

async def evidence(rt,ident,run_id,attempt):
    from .recovery import inspect_tasks
    rows=await inspect_tasks(rt)
    item=next((i for i in rows if i['id']==ident and i['run_id']==run_id and i['attempt']==attempt),None)
    if not item or item['reason'] in ('overdue','monitor','missing'):raise ValueError('任务已变化或同步过期，请重新检查。')
    spec=next(s for k,s in rt.config['github_tasks'].items() if 'github.'+k+'.'+task_binding(s)==ident)
    client=CheckinGitHub(rt.session,spec)
    try:
        async with asyncio.timeout(39):
            prefix=f'/actions/runs/{int(run_id)}/attempts/{int(attempt)}'
            run=await client.request('GET',prefix)
            if not bound_run(spec,run) or str(run['id'])!=run_id or run['run_attempt']!=attempt:raise ValueError()
            jobs=await client.request('GET',prefix+'/jobs?per_page=100')
            if jobs.get('total_count')!=1:raise ValueError()
            job=jobs['jobs'][0]
            lines=log_lines(await client.job_log(job['id']))
            selected=excerpts(lines)
            steps=[dict(name=x['name'][:70],result=x.get('conclusion')) for x in job['steps'] if not DENY.search(x['name'])]
            # Avoid positive inference when output is ambiguous, truncated, or spans multiple accounts.
            complete=(job['conclusion']=='success' and len(selected)<36 and len(set(re.findall(r'账号\s*\d+','\n'.join(lines))))<=1
                      and not any(BAD.search(x) and re.search('签到|备份|同步|打卡|领取|登录失败|认证失败',x) for x in lines))
            return dict(run_id=run_id,attempt=attempt,job_id=str(job['id']),conclusion=run['conclusion'],adapter=spec['adapter'],
                        workflow=spec['workflow'],step=spec.get('step',''),steps=steps,complete=complete,lines=selected)
    except Exception:raise ValueError('无法核实本次运行、分支、单作业边界或日志，不改判。') from None

def checkin_result(data):
    """Classify only the primary WorkBuddy check-in, never a generic workflow."""
    if not data.get('complete') or data.get('adapter')!='workflow' or data.get('conclusion')!='success':return ''
    lines=data['lines']
    if len(set(re.findall(r'账号\s*\d+', '\n'.join(lines))))>1:return ''
    success=''
    warnings=False
    for line in lines:
        text=re.sub(r'^\s*(?:\[[^]]{1,32}\]\s*)*','',line)
        if re.search(r'未签到|签到.{0,6}(?:失败|异常|错误)|登录失败|认证失败|凭据过期|未登录|签到未成功|尚未签到|模拟|示例|测试|dry.run',text,re.I):return ''
        if BAD.search(text):
            if not success or not re.fullmatch(r'[⚠️✗\s]*(?:bootstrap 失败[：:]\s*HTTP \d{3}|解锁\s*App\s*强大能力[：:]\s*触发失败，下轮重试|App 会话清理未成功（不影响任务到账）)\s*',text,re.I):return ''
            warnings=True
        elif re.fullmatch(r'✅\s*签到(?:成功(?:\s*\+\d+积分)?|[：:]\s*今[日天]已签到)(?:[（(][^？?]*[）)])?\s*',text):
            success='今天已签到' if '已签到' in text else '签到成功'
    return success+('，附加步骤有警告' if warnings else '') if success else ''

def buddy(item):
    return 'workbuddy' in item.get('name','').lower().replace(' ','')

def learn(w,item,data,marker,secondary=''):
    if (item['status']!='unknown' or item['reason']!='unknown' or data['run_id']!=item['run_id']
        or data['attempt']!=item['attempt'] or (not match(data,marker,secondary) and not (buddy(item) and checkin_result(data)))):raise ValueError('证据不足或存在矛盾，保留待核实。')
    rules=w.get('rules',{})
    old=rules.get(item['id'],{})
    patterns=old.get('patterns',[[old['marker'],old.get('secondary','')]] if old else [])
    pair=[marker,secondary]
    patterns=([pair]+[p for p in patterns if p!=pair])[:16]
    rules[item['id']]=dict(patterns=patterns,id=item['id'],name=item['name'],marker=marker,secondary=secondary,source=data['run_id'])
    w.put('rules',rules)
    w.put('review:'+item['id'],None)
    w.event('learning','业务核验规则 · '+item['name'],'来源运行 '+data['run_id']+'，匹配「'+marker+'」。仅用于核验，允许随时撤销。'+('非阻断警告为「'+secondary+'」' if secondary else ''),'已登记')

async def reconcile(w,desk,items,force=False):
    rules=w.get('rules',{})
    async def check(item):
        ident=item['id']
        rule=rules.get(ident)
        primary=buddy(item)
        if not primary and not rule:return item
        if item['status']!='unknown' or item['reason']!='unknown' or not item.get('run_id'):return item
        key='review:'+ident
        patterns=rule.get('patterns',[[rule['marker'],rule.get('secondary','')]]) if rule else []
        current=['4.0',item['run_id'],item['attempt'],patterns]
        cached=w.get(key) or {}
        if force or cached.get('source')!=current or cached.get('until',0)<w.now():
            try:
                data=await desk.call('evidence',id=ident,run_id=item['run_id'],attempt=item['attempt'])
                if w.get('rules',{}).get(ident)!=rule:return item
                if data['run_id']!=item['run_id'] or data['attempt']!=item['attempt']:return item
                label=checkin_result(data) if primary else next((m for m,sec in patterns if match(data,m,sec)),'')
                cached=dict(source=current,until=w.now()+(86400 if label else 600),label=label)
                w.put(key,cached)
            except (ValueError,KeyError,TimeoutError):return item
        label=cached.get('label')
        if not label:return item
        return dict(item,status='success',reason='log_evidence',available=False,retryable=False,
                    detail='已核实 · '+label+'（运行 '+item['run_id']+' 日志）')
    return list(await asyncio.gather(*(check(i) for i in items)))

async def read(tools,name):
    items=[i for i in tools.w.get('tasks',[]) if i['name']==name]
    if len(items)!=1:raise ValueError('请先用 tasks 确认唯一任务全名。')
    item=items[0]
    data=await tools.rt.call('evidence',id=item['id'],run_id=item['run_id'],attempt=item['attempt'])
    tools.observed[name]=(item,data)
    return data

async def apply(tools):
    name,marker,secondary=tools.rule
    item,data=tools.observed[name]
    w=tools.w
    if not can_write(w):raise ValueError('当前为观察模式或已暂停。')
    if not any(x['id']==item['id'] and x['run_id']==item['run_id'] and x['attempt']==item['attempt'] for x in w.get('tasks',[])):
        raise ValueError('任务已变更，未应用。')
    before=w.get('rules',{})
    learn(w,item,data,marker,secondary)
    try:
        updated=(await reconcile(w,tools.rt,[item],True))[0]
        if updated['status']!='success' or not can_write(w):raise ValueError('复核未通过，规则已回退。')
        items=w.get('tasks',[])
        if not any(x['id']==item['id'] and x['run_id']==item['run_id'] and x['attempt']==item['attempt'] for x in items):
            raise ValueError('运行记录已变化，规则已回退。')
        w.put('tasks',[updated if x['id']==item['id'] else x for x in items])
        w.resolve(item['id'],updated['detail'])
        w.event('verification',name,updated['detail'],'已核实')
        return updated['detail']
    except BaseException:
        w.put('rules',before)
        w.put('review:'+item['id'],None)
        raise
