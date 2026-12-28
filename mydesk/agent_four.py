"""Durable user choices and data-only conditional tasks. No model or shell in tick()."""
import re
from uuid import uuid4
from datetime import datetime

POLICY='important'
def important(subject,status,approval=False):
    if approval or subject.startswith(('decision:','automation:')):return True
    if subject.startswith(('advice','brief:','retry:','job:','learning','verification')):return False
    if subject.startswith('github.'):return status in ('任务失败','等待授权')
    if status in ('已恢复','已完成','已核实','已生成','已验证','已切换','已保存','已登记','部分异常','建议'):return False
    if subject=='cleanup':return status=='需检查'
    return status!='待核实' or subject.startswith(('offline:','service.'))

def permit(w,subject,status,approval=False):
    if subject.startswith('github.') and status=='待核实':return False
    return w.get('notify_level',POLICY)=='all' or important(subject,status,approval)

def date_of(x,w):
    try:return datetime.fromisoformat(x.replace('Z','+00:00')).astimezone(w.zone).date().isoformat()
    except (AttributeError,ValueError):return ''

def automation(w,params):
    kind=params['kind']
    target=params.get('target','').strip()
    host=params.get('host','beijing')
    threshold=params.get('threshold',85)
    minutes=params.get('minutes',0)
    samples=params.get('samples',1)
    if kind not in ('cpu','ram','disk','site','task','mail') or host not in ('beijing','la'):raise ValueError('条件不支持')
    if kind in ('site','task','mail') and not target:raise ValueError('请提供明确的站点、任务或邮件关键词')
    if not 1<=threshold<=100 or not 0<=minutes<=1440 or not 1<=samples<=30:raise ValueError('条件范围无效')
    desc={'cpu':'CPU','ram':'内存','disk':'磁盘','site':'站点不可用','task':'任务失败','mail':'未读邮件'}[kind]
    if kind in ('cpu','ram','disk'):desc+=' ≥ '+str(threshold)+'%'
    if kind not in ('mail','task'):desc=('北京' if host=='beijing' else '洛杉矶')+' · '+desc
    if target:desc+=' · '+target
    if samples>1:desc+=f' · 连续 {samples} 次'
    if minutes:desc+=f' · 持续 {minutes} 分钟'
    return dict(kind=kind,target=target,host=host,threshold=threshold,minutes=minutes,samples=samples,title=desc)

def add(w,rule):
    rows=w.get('automations',{})
    for i,r in rows.items():
        if all(r.get(k)==v for k,v in rule.items()):return i
    if len(rows)>=50:raise ValueError('最多保留 50 条自动化，请先清理不用的规则')
    ident=uuid4().hex
    rows[ident]=dict(rule,id=ident,enabled=True,created=w.now())
    w.put('automations',rows)
    return ident

def evaluate(w,rule,mail):
    kind,target=rule['kind'],rule['target']
    if kind=='task':
        row=next((r for r in w.get('tasks',[]) if r['name']==target),None)
        if not row or row.get('status') not in ('success','failed','auth'):return None,None
        return row['status']!='success',str(row.get('run_id'))+':'+str(row.get('attempt'))
    if kind=='mail':
        if mail is None or mail.get('error'):return None,None
        accounts=mail.get('accounts',[])
        if any(a.get('error') for a in accounts):return None,None
        items=[x for a in accounts for x in a.get('items',[])] or mail.get('items',[])
        matched=any(x.get('unread') and target.casefold() in (str(x.get('subject',''))+' '+str(x.get('sender',''))).casefold() for x in items)
        return matched,w.now()//60
    at,data=w.latest(rule['host'])
    if not at or not 0<=w.now()-at<210:return None,None
    if kind=='site':
        row=next((r for r in data.get('sites',[]) if r.get('name')==target),{})
        if row.get('status') not in ('up','down'):return None,None
        return row['status']=='down',at
    v=data.get('metrics',{}).get(kind)
    return (v>=rule['threshold'],at) if type(v) in (int,float) else (None,None)

async def tick(w,desk):
    rules=w.get('automations',{})
    if not rules or w.cfg['paused'] or w.get('mode')!='managed' or (w.path/'PAUSE').exists():return
    mail=None
    if any(r['enabled'] and r['kind']=='mail' for r in rules.values()):
        mail=(await desk.snapshot()).get('feeds',{}).get('mail',{}).get('data')
        if w.cfg['paused'] or w.get('mode')!='managed' or rules!=w.get('automations',{}):return
    for key,rule in rules.items():
        if not rule['enabled']:continue
        active,sample=evaluate(w,rule,mail)
        subject='automation:'+key
        if active is not True:
            for field in ('since','last','count'):rule.pop(field,None)
            if active is False and w.current(subject):w.resolve(subject,'条件已解除')
            continue
        rule.setdefault('since',w.now())
        if sample!=rule.get('last'):
            rule['count']=rule.get('count',0)+1
            rule['last']=sample
        if rule['count']>=rule['samples'] and w.now()-rule['since']>=rule['minutes']*60 and not w.current(subject):
            w.event(subject,rule['title'],'自定义条件持续满足，请检查相关项目。','条件触发',active=True,notify=True)
            rule['fired']=w.now()
    w.put('automations',rules)

def apply_setting(w,data):
    op=data['op']
    if op=='alerts':
        if data.get('level') not in ('important','all'):raise ValueError('请选择通知级别')
        w.put('notify_level',data['level'])
        w.event('settings','通知偏好','仅重要异常' if data['level']=='important' else '全部动态','已保存')
    elif op=='automation':
        rules=w.get('automations',{})
        key=data.get('id')
        if key not in rules:raise ValueError('自动化已变化')
        if data.get('delete') is True:del rules[key]
        elif type(data.get('enabled')) is bool:
            rules[key]['enabled']=data['enabled']
            for field in ('since','last','count'):rules[key].pop(field,None)
        else:raise ValueError('无效操作')
        w.put('automations',rules)
        if key not in rules or not rules[key]['enabled']:
            w.db.execute('UPDATE events SET active=0,notify=0 WHERE subject=?',('automation:'+key,))
    elif op=='image_config':
        profile={k:data.get(k) for k in ('model','size','quality','n')}
        if (profile['model'] not in ('flare','sunburst') or profile['size'] not in ('auto','1024x1024','1536x1024','1024x1536','2560x1440','1440x2560')
            or profile['quality'] not in ('auto','low','medium','high') or type(profile['n'])!=int or profile['n'] not in (1,2,4)):raise ValueError('图片参数无效')
        w.put('image_config',profile)
    elif op=='suspend':
        if type(data.get('paused'))!=bool:raise ValueError('状态无效')
        w.manage(dict(op='settings',paused=data['paused']))
    else:raise ValueError('不支持的设置')

def profile(w):
    return dict(alerts=w.get('notify_level',POLICY),paused=w.cfg['paused'],
                memory=[dict(id=r[0],body=r[1]) for r in w.db.execute('SELECT id,body FROM memory ORDER BY rowid DESC LIMIT 100')],
                automations=list(w.get('automations',{}).values()),
                image_config=w.get('image_config',dict(model='flare',size='auto',quality='auto',n=1)))

def stats(engine):
    import json
    rows={}
    with engine.store.connect() as db:
        for r in db.execute("select view,state from dsh_tasks where owner=? and created>=? and state not in ('running','queued','approval')",(engine.user,engine.watch.now()-2592000)):
            v=json.loads(r[0])
            model=v.get('model')
            if not model:continue
            x=rows.setdefault(model,dict(model=model,count=0,measured=0,total=0,usd=0,completed=0,unknown=0))
            x['count']+=1
            if 'elapsed_ms' in v:
                x['measured']+=1
                x['total']+=v['elapsed_ms']
            x['completed']+=int(v.get('outcome') in ('verified','completed','answered'))
            x['usd']+=(v.get('usage') or {}).get('usd',0)
            x['unknown']+=int('outcome' not in v)
    for x in rows.values():
        x['seconds']=round(x['total']/max(x['measured'],1)/1000,1) if x['measured'] else '—'
        scored=x['count']-x['unknown']
        x['rate']=round(x['completed']*100/scored,1) if scored else '—'
        x['unknown']=0
    return list(rows.values())

def environment():
    return [dict(name='北京',value='Linux · 原生 Codex · 非 root'),
            dict(name='洛杉矶',value='签名节点 · 诊断及失败服务恢复'),
            dict(name='Android 源码',value='未接入编译节点'),
            dict(name='Android SDK',value='开发机本地配置'),
            dict(name='签名',value='仅 Windows 本机，未接入服务器')]

async def approve(engine,job,text):
    import asyncio
    d=job.data
    job.signal=asyncio.Event()
    job.answer=None
    job.proof=''
    job.in_effect=False
    d.update(state='approval',progress='等待确认',approval_id=uuid4().hex,reply=text+'\n15 分钟内有效，仅批准本次。')
    engine.persist(job)
    try:await asyncio.wait_for(job.signal.wait(),900)
    except TimeoutError:return False
    return bool(job.answer and job.proof and not d['amendments'])

async def commit(engine,job,turn,tools):
    from . import agent_media
    from .investigation import can_write
    from .steward import SENSITIVE
    from .assistant import _reply
    w=engine.watch
    name,p=tools.plan4
    if job.data['amendments'] or any([tools.maintenance,tools.repair_ids,tools.proposal,tools.dns_change,tools.rule]):
        return _reply('一次仅处理一个变更，请分开提出。',outcome='blocked')
    if name=='condition_task' and tools.untrusted:
        tools.message_lookup.check(turn['text'],p['params'])
    elif name!='image_request' and tools.untrusted:raise ValueError('请单独提出此项设置。')
    if name=='provider_setup':
        return dict(_reply('请核对要接入的域名，在手机卡片内填写密钥。'),provider_setup=p)
    if name=='assistant_limits':
        from .assistant_controls import normalize
        p=normalize(w,p)
        if p['action']=='quiet':
            question='修改消息静默时段 · '+p['start']+' 至 '+p['end'] if p['start']!=p['end'] else '关闭消息静默时段'
        else:
            question=('修改每日模型调用上限' if p['action']=='budget' else '仅今天调整模型调用上限')+'为 '+str(p['value'])+' 次，可能产生额外费用'
    elif name=='follow_reminder':
        mins=p['minutes']
        what='每 %d 分钟重复直至完成'%mins if mins else '停止重复，保留原提醒'
        question=f"提醒「{p['title']}」 · {what}"
    elif name=='service_expectation':
        from .steward import NAMES
        from .service_expectations import description,info,stored,subject
        if not can_write(w):raise ValueError('已暂停或仅观察，未更改监控规则。')
        existing=stored(w).get(subject(p['host'],p['name']))
        if existing and existing['kind']==p['kind'] and existing['expected']==p['expected']:
            row=info(w,existing)
            tools.trace.append('原规则保持不变 · '+description(row))
            return _reply('原规则已生效 · '+description(row),outcome='verified')
        what={'stopped':'应停止，意外启动告警，关闭自动重启授权。','running':'应运行，持续异常告警。',
              'default':'撤销自定义规则，恢复默认监控。'}[p['expected']]
        question=NAMES.get(p['host'],p['host'])+' · '+p['name']+' · '+what+'仅改监控，不启停服务。'
    elif name=='condition_task':
        if not can_write(w):raise ValueError('当前暂停或仅观察，未修改条件任务。')
        question=p['summary']
    elif name=='automation_rule':
        if not can_write(w) or SENSITIVE.search(p['target']):raise ValueError('当前暂停或条件中含敏感内容。')
        question='新增自动化 · '+p['title']+'\n条件触发时提醒一次，恢复后重新布防。'
    elif name=='remember_preference':
        if SENSITIVE.search(p['text']) or not p['text'].strip():raise ValueError('不保存凭据或空白内容。')
        question='保存为跨会话偏好？\n'+p['text']
    elif name=='alert_policy':
        question='修改主动通知策略 · '+('仅重要异常，保留个人提醒与审批' if p['level']=='important' else '接收日常动态，待核实签到仍静默')
    elif name=='image_request':
        question,packet=agent_media.plan(engine,turn,p,job.data.get('attachment'))
    else:raise ValueError('未知申请')
    from .autopilot import picture,routine,log_auto
    text=turn['text']
    automatic=name not in ('condition_task','assistant_limits') and routine(w,name,p,text)
    if name=='image_request':
        opt=packet[1]
        attachment=job.data.get('attachment') or {}
        photo=attachment.get('mime') in ('image/png','image/jpeg')
        explicit_edit=photo and any(x in text for x in ('修改','编辑','改成','换成','重绘','美化','修图'))
        automatic=((not tools.untrusted or explicit_edit) and can_write(w) and w.get('mode')=='managed'
                   and not {'mail','inbox','web_search','read_file','save_file'}.intersection(tools.sources)
                   and (not attachment or explicit_edit) and picture(('修改图片 '+text) if explicit_edit else text,opt))
    if automatic:
        label={'image_request':'单张普通图片','follow_reminder':'持续提醒','remember_preference':'普通记忆',
               'automation_rule':'只读监控条件','alert_policy':'通知偏好','service_expectation':'可撤销的服务预期状态'}[name]
        log_auto(w,tools,label)
    elif not await approve(engine,job,question):return _reply('未批准或已过期，没有执行。',outcome='rejected')
    job.in_effect=True
    job.update('正在执行并核实','')
    if name=='condition_task':
        from .conditions import request
        if not can_write(w):raise ValueError('当前暂停或仅观察，未修改条件任务。')
        result=await request(engine.operator.runtime,'condition_apply',params=p['params'],expected=question)
        tools.trace.append(result['summary'])
        return _reply('已保存 · '+result['summary'],changed=True,outcome='verified')
    if name=='image_request':
        job.update('正在生成图片','')
        w.consume()
        return await agent_media.generate(engine,turn,packet)
    if name=='assistant_limits':
        from .assistant_controls import apply_limit
        question=apply_limit(w,p)
    elif name=='follow_reminder':
        rt=engine.operator.runtime
        await rt.command('reminder/nag',dict(id=p['id'],revision=p['revision'],minutes=mins))
        rows=(await rt.snapshot())['reminders']
        if not any(r['id']==p['id'] and r['revision']==p['revision'] and r.get('nag_minutes',0)==mins for r in rows):
            raise ValueError('未核实提醒设置，请刷新后查看。')
        turn['context'].update(reminder_id=p['id'],reminder_title=p['title'])
    elif name=='service_expectation':
        from .service_expectations import change
        question=change(w,p)
        tools.trace.append(question)
    elif name=='automation_rule':
        if not can_write(w):raise ValueError('自动运行已暂停。')
        key=add(w,p)
        if not w.get('automations',{}).get(key,{}).get('enabled'):raise ValueError('同一条件已暂停，请在设置中启用。')
    elif name=='remember_preference':
        if not w.db.execute('select 1 from memory where body=?',(p['text'].strip(),)).fetchone():
            w.manage(dict(op='remember',text=p['text']))
        if not w.db.execute('select 1 from memory where body=?',(p['text'].strip(),)).fetchone():raise ValueError('记忆未保存')
        question='长期记忆 · '+p['text']
    elif name=='alert_policy':
        apply_setting(w,dict(op='alerts',**p))
        if w.get('notify_level')!=p['level']:raise ValueError('通知策略未更新')
    return _reply('已核实 · '+question,changed=True,outcome='verified')

def outcome(result,state):
    if state!='done':return state
    if result.get('outcome'):return result['outcome']
    if result.get('changed'):
        return 'verified' if '已核实' in result.get('reply','') else 'completed'
    text=result.get('reply','')
    if re.search('已拒绝|未批准|已取消|已过期',text):return 'rejected'
    if re.search('无法|未能|不支持|没有权限|不能直接|未完成|未执行|未修改|没找到|不能修改',text):return 'blocked'
    if re.search('请提供|请明确|请指定|请确认|[?？]$',text):return 'waiting'
    return 'answered'
