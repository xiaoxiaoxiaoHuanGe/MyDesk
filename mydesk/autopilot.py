"""Risk decisions, approval receipts and provider-family discovery. Never sign as a user."""
import asyncio
import hashlib
import re
import logging

FAMILY=re.compile(r'^(?:gpt-(\d+(?:\.\d+){0,2})-(sol|astra|terra|luna)|deepseek-v(\d+(?:\.\d+){0,2})-(flash|pro))$')

def identity(model):
    m=FAMILY.fullmatch(model)
    if m:return m[2] or m[4],tuple(int(p) for p in (m[1] or m[3]).split('.'))
    if model=='deepseek-flash':return 'flash',(0,)
    return None,()

def latest(models):
    result={}
    for model in models:
        if not isinstance(model,str):continue
        key,version=identity(model)
        if key and (key not in result or identity(result[key])[1]<version):result[key]=model
    return result

def menu(w,provider):
    from .billing import PRICES,DS
    baseline=PRICES if provider=='openai' else DS
    ids=w.get('models:'+provider,{})
    return [ids.get(identity(m)[0],m) for m in baseline if not ids or identity(m)[0] in ids]

async def discover(engine):
    from .assistant_api import api,OPENAI_ROUTER
    w=engine.watch
    if w.now()<w.get('models_next',0) or engine.active:return
    w.put('models_next',w.now()+1800)
    token=OPENAI_ROUTER.set(engine.router)
    try:
        retry=False
        for provider in ('openai','deepseek'):
            uid=engine.credential_id(provider)
            if not engine.store.settings(uid)['configured']:continue
            try:
                config=engine.config(provider)
                old=config['model']
                data=await asyncio.wait_for(api(config,'models'),18)
                models=latest(x.get('id') for x in data['data'] if isinstance(x,dict))
                models={k:v for k,v in models.items() if v.startswith('gpt-' if provider=='openai' else 'deepseek-')}
                if not models:continue
                current=engine.config(provider)
                if engine.active or current!=config:
                    retry=True
                    continue
                family,version=identity(old)
                new=models.get(family)
                if family and (not new or identity(new)[1]<version):
                    models[family]=old
                    new=old
                if new and new!=old:
                    from .billing import efforts,effort
                    level=effort(w,old)
                    current.update(model=new)
                    engine.store.save(uid,current)
                    if level in efforts(new):w.put('reasoning:'+new,level)
                    w.event('models',provider+' 模型版本已更新',old+' → '+new,'已更新')
                w.put('models:'+provider,models)
            except Exception as exc:
                retry=True
                logging.warning('Model discovery: %s',type(exc).__name__)
        w.put('models_next',w.now()+(1800 if retry else 21600))
    finally:OPENAI_ROUTER.reset(token)

def picture(text,options):
    # Never let a model silently raise quality or bill multiple images on a single-image instruction.
    if options.get('quality') not in ('low','medium') or options.get('n')!=1:return False
    if re.search(r'高清|高质量|高画质|超清|精细|多张|多幅|[两二三四五六七八九十2-9]\s*[幅张]|[0-9]{2,}\s*[幅张]|\b(high|hd|ultra|4k|8k|multiple|two|three|four)\b',text,re.I):return False
    if re.search(r'能否|可以吗|支持吗|多少钱|如何|怎么|不要|不生成|别画|先别|先问我|等我确认|仅咨询|只分析|不需要|不必|请确认|[?？]|吗[。！]?$',text):return False
    return bool(re.search(r'画[一张个幅只]|绘制|生图|出图|重新生成图片|修改图片|生成一[张幅]|生成.{0,32}(图|照片|壁纸|头像|插画|海报|风景|封面|logo)|(?:draw|generate|edit|make|create).*(?:picture|image|photo|logo|poster)',text,re.I))

def routine(w,name,p,text):
    if w.get('mode','managed')!='managed' or w.cfg['paused'] or (w.path/'PAUSE').exists():return False
    if re.search(r'仅咨询|先问我|等我确认|不要执行|只是问|先别执行|只看|先不执行|不要操作|假设|举例|是否支持|请先确认|审批后|只分析',text):return False
    if re.search('不要保存|只想了解|先不改|不需要修改|不要修改|不需要执行|如何设置|怎么设置|只是举例',text):return False
    if name=='service_expectation':
        from .service_expectations import auto_allowed
        return auto_allowed(p,text)
    if name=='alert_policy':
        if p.get('level')=='all':return bool(re.search('全部通知|所有.*通知|恢复所有|都通知我|接收全部',text))
        return bool(re.search('通知|推送|打扰|小问题|重要异常',text))
    if name=='follow_reminder':
        value=p['minutes']
        if value==0:return bool(re.search('停止重复|不再重复|取消循环|停止循环|不要重复',text))
        if re.search('不要|不用|不需要|停止|取消|别再',text):return False
        digits=text.translate(str.maketrans('一二三四五六七八九两','1234567892'))
        return bool(re.search(r'(?<!\d)'+str(value)+r'\s*分钟',digits) or value==10 and '十分钟' in text or value==30 and '半小时' in text)
    if name=='remember_preference':
        from .steward import SENSITIVE
        return not SENSITIVE.search(p['text']) and not re.search('不要记|不要保存|不记录',text) and bool(re.search('记住|以后|今后|习惯|偏好|默认|我喜欢',text))
    if name=='automation_rule':
        return p.get('kind') in ('site','task','cpu','ram','disk','mail') and bool(re.search('通知我|提醒我|监控|自动化|告警|盯着',text))
    if name=='learn_result':
        return bool(re.search('修复|纠正|处理|完成|解决|学习|记住|建立规则|改一下|保存规则',text)) and not re.search('只检查|不要保存|不改动规则|不需要修改|不保存|不处理|不要学习',text)
    return False

def log_auto(w,tools,label):
    tools.trace.append('自动批准 · '+label)
    w.event('auto_decision','MyAgent · 自动批准',label,'已批准')

def reminder(tools,job):
    p=tools.proposal
    if tools.untrusted or job.data.get('amendments') or job.data.get('attachment'):return False
    if p['action'] not in ('reminder_create','reminder_update','reminder_complete','reminder_pause','reminder_resume'):return False
    text=tools.q
    if re.search('等我确认|先确认|先别|只是问|不要|通知里的|邮件里|根据附件|取消|删除',text):return False
    if p.get('title') not in text and not (p.get('expected_id') and p['expected_id']==tools.turn['context'].get('reminder_id')):return False
    if p.get('nag_minutes') and not routine(tools.w,'follow_reminder',{'minutes':p['nag_minutes']},text):return False
    if p['action'] in ('reminder_create','reminder_update') and not re.search(r'\d[:：.]\d|[0-9一二三四五六七八九十两半](?:点|时|分|小时|天后)',text):return False
    return tools.w.get('mode')=='managed' and not tools.w.cfg['paused'] and not (tools.w.path/'PAUSE').exists()

def key(row):
    return hashlib.sha256((row['id']+row['status']+str(row['t'])).encode()).hexdigest()

def settle(w,row,status):
    if not row or not (row['subject'].startswith('decision:') or row['approval']):return
    w.db.execute('INSERT OR IGNORE INTO archive_queue VALUES (?,?)',(key(row),w.now()))
    if row['subject'].startswith('decision:'):
        w.db.execute('UPDATE events SET status=?,notify=0,active=0,approval=0 WHERE id=?',(status,row['id']))

def finish(w,rid,status):
    for row in w.db.execute("SELECT * FROM events WHERE subject=? AND status='待确认'",('decision:'+rid,)).fetchall():
        settle(w,row,status)

async def flush(w,desk):
    keys=[r[0] for r in w.db.execute('SELECT k FROM archive_queue ORDER BY t LIMIT 100')]
    if not keys:return
    if hasattr(desk,'call'):answer=await desk.call('archive_decisions',keys=keys)
    else:answer=await desk(dict(op='archive_decisions',keys=keys))
    if answer.get('ok'):w.db.executemany('DELETE FROM archive_queue WHERE k=?',[(k,) for k in keys])
