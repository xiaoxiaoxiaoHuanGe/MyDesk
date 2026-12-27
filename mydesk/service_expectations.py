"""Verified, per-host service expectations. No service control or model calls here."""
import re
from uuid import uuid4

from .steward import NAMES, SENSITIVE, stamp

STORE = 'service_expectations.v1'
LABEL = {'stopped':'停止', 'running':'运行', 'default':'默认监控'}
NAME = re.compile(r'[A-Za-z0-9_][A-Za-z0-9_.@:-]{0,119}')


def subject(host, name):
    return 'service.' + host + '.' + name


def stored(w):
    return w.get(STORE, {})


def valid_target(w, host, kind, name, expected):
    if (not isinstance(host,str) or host not in w.tokens or kind not in ('docker','systemd')
            or not isinstance(name,str) or not NAME.fullmatch(name) or SENSITIVE.search(name)
            or not isinstance(expected,str) or expected not in LABEL):
        raise ValueError('请核对受监控的主机、服务类型、完整名称和预期状态。')


def assess(w, rule, t, body):
    """Never infer a stopped service from absence, bad inventory or a stale heartbeat."""
    now = w.now()
    source = body.get('inventory_at',t)
    if (not t or not 0 <= now-t < 210 or type(source) not in (int,float)
            or not -150 <= now-source < 210 or body.get('inventory_status','up') not in ('ok','up')):
        return 'unknown','采样过期或不可用'
    rows = [x for x in body.get('services',[]) if x.get('name') == rule['name']]
    if len(rows)!=1 or rows[0].get('kind') != rule['kind']:
        return 'unknown','未采集到唯一的同类服务'
    row=rows[0]
    state=row.get('state')
    docker=rule['kind']=='docker'
    stopped=state in (('exited','created') if docker else ('inactive',))
    running=state == ('running' if docker else 'active')
    restarting=docker and state=='restarting'
    if rule['expected']=='stopped':
        if stopped:return 'match','已停止'
        if running or restarting:return 'mismatch','正在重启' if restarting else '正在运行'
    else:
        if stopped:return 'mismatch','已停止'
        if running and row.get('status')=='up':return 'match','运行正常'
        if row.get('status')=='down' or restarting or state in ('paused','dead','failed'):
            return 'mismatch','服务异常'
    return 'unknown','状态待核实'


def info(w, rule, sample=None):
    t,body=sample if sample is not None else w.latest(rule['host'])
    status,actual=assess(w,rule,t,body)
    return dict(rule,host_name=NAMES.get(rule['host'],rule['host']),actual=actual,
                status=status,observed_at=stamp(t) if t else '')


def listing(w):
    rules=stored(w)
    samples={host:w.latest(host) for host in {r['host'] for r in rules.values()}}
    return [info(w,r,samples[r['host']]) for r in rules.values()]


def projected(w, host, t, sample):
    """Derive the view for the UI and assistant without overwriting the raw evidence."""
    rules=stored(w)
    if not rules:return sample
    rows=[]
    for row in sample.get('services',[]):
        rule=rules.get(subject(host,row['name']))
        if rule and rule['kind']==row.get('kind'):
            status,actual=assess(w,rule,t,sample)
            row=dict(row,raw_status=row.get('status'),expected=rule['expected'],actual=actual,
                     status={'match':'up','mismatch':'down','unknown':'unknown'}[status])
        rows.append(row)
    return dict(sample,services=rows)


def description(row):
    return (row['host_name']+' · '+row['name']+' · 预期'+LABEL[row['expected']]+
            '，实际'+row['actual']+' · 采样 '+row['observed_at'])


def retire(w,key,detail):
    row=w.current(key)
    if not row:return
    from .autopilot import key as notice_id
    # Retire only this incident's notification, including a delivery still in flight.
    w.db.execute('INSERT OR IGNORE INTO archive_queue VALUES (?,?)',(notice_id(row),w.now()))
    if row['status']=='意外启动':
        detail='曾于 '+stamp(row['created'])+' 检测到意外启动。'+detail
    w.event(key,row['title'],detail,'已恢复',notify=False)


def observe_rule(w,rule,ts,sample,action=None):
    key=subject(rule['host'],rule['name'])
    title=NAMES.get(rule['host'],rule['host'])+' · '+rule['name']
    status,actual=assess(w,rule,ts,sample)
    if status=='unknown':
        w.put('counter:'+key,[0,0])
        return
    if rule['expected']=='stopped':
        if status=='match':
            retire(w,key,'已停止，符合预期。')
        elif not w.current(key):
            w.event(key,title,'预期停止，实际'+actual+'。仅告警，未自动启停服务。',
                    '意外启动',active=True,notify=True)
        return
    return w.observe(key,title,'up' if status=='match' else 'down',action,
                     note='预期运行，实际'+actual+'。')


def prepare(w,params):
    """Bind a proposal to one exact service and to the current rule revision."""
    from .investigation import can_write
    if not can_write(w):raise ValueError('仅观察或已暂停，未更改监控规则。')
    host,kind,name,expected=(params.get(k) for k in ('host','kind','name','expected'))
    valid_target(w,host,kind,name,expected)
    old=stored(w).get(subject(host,name))
    if old and old['kind']!=kind:raise ValueError('同名服务类型已变化，请先核对旧规则。')
    rule=dict(host=host,kind=kind,name=name,expected=expected)
    if expected=='default':
        if not old:raise ValueError('没有该服务的自定义规则。')
    elif info(w,rule)['status']=='unknown':
        raise ValueError('未获取新鲜、唯一的服务状态，请核对名称和采集情况。')
    return dict(rule,previous=old['id'] if old else '')


def change(w,data):
    """Atomically install/revise one rule, retire obsolete work and check the latest sample."""
    with w.db:
        w.db.execute('BEGIN IMMEDIATE')
        rules=stored(w)
        if 'id' in data:
            old=next((v for v in rules.values() if v['id']==data['id']),None)
            if not old:raise ValueError('预期状态已变化，请刷新后重试。')
            data=dict(old,expected=data.get('expected'),previous=old['id'])
        rule=prepare(w,data)
        version=rule.pop('previous')
        host,name,expected=rule['host'],rule['name'],rule['expected']
        key=subject(host,name)
        title=NAMES.get(host,host)+' · '+name
        if rules.get(key,{}).get('expected')==expected:
            return '原规则已生效 · '+description(info(w,rules[key]))
        if data.get('previous','')!=version:
            raise ValueError('规则已变化，请重新核对。')
        active=w.current(key)
        if active and active['status']=='已派发':raise ValueError('已有恢复动作在途，请等待回执。')
        retire(w,key,'监控规则已变更，原告警结案。')
        w.put('counter:'+key,[0,0])
        w.put('stopped:'+key,False)
        if expected=='default':
            del rules[key]
            detail=title+' · 已撤销预期状态，恢复默认监控。未启停服务。'
        else:
            rule.update(id=uuid4().hex)
            rules[key]=rule
            if expected=='stopped':
                w.put('allow:'+key,False)
            detail=description(info(w,rule))+'。未启停服务。'
        w.put(STORE,rules)
        if stored(w)!=rules:raise ValueError('监控规则未保存')
        w.event('settings',title+' · 预期状态',detail,'已保存')
        if expected!='default':observe_rule(w,rule,*w.latest(host))
        return detail


def auto_allowed(p,text):
    """Only an explicit target and direction can skip a one-time phone confirmation."""
    if p['expected']=='default' or p.get('previous'):return False
    if not re.search(r'(?<![A-Za-z0-9_.@:-])'+re.escape(p['name'])+r'(?![A-Za-z0-9_.@:-])',text):return False
    if not any(x in text for x in (p['host'],NAMES.get(p['host'],'').removesuffix('服务器')) if x):return False
    if re.search('不(?:要|用|必|需要)?(?:再)?(?:设|更改|改|修改|记|保存)|禁止|别改|不要把|不要将|不要让|如果|假如|仅本次|这次|只检查|只查|是否|能否|[?？]|邮件|日志|网页|附件|http',text):return False
    if not re.search('以后|今后|长期|一直|设为|设成|设置|记住|监控规则',text):return False
    stop=bool(re.search(r'(?:停止|停着|停机|停用|关闭)(?:状态)?(?:才|就|算|为|是|算作|视为|属于|都|才算|时){0,4}正常|应(?:该)?(?:保持)?停止|只.{0,5}启动.{0,4}(?:告警|通知)',text))
    run=bool(re.search(r'运行(?:状态)?(?:才|就|算|为|是|才算){1,3}正常|应(?:该)?(?:保持)?运行|只.{0,5}停止.{0,4}(?:告警|通知)',text))
    return stop!=run and stop==(p['expected']=='stopped')


QUIET=re.compile(r'静默|(?:不(?:用|必|需要|要|再)|无需|别).{0,12}(?:通知|提醒|发信息|发消息|回|打扰|告警|提示|发给我)|(?:仅|只).{0,18}(?:提醒|通知|告警|回复|反馈)|no (?:reply|message)|silent|only (?:alert|notify)',re.I)
class AlertRequired(ValueError):
    """A verified mismatch is a successful read, never a successful silent check."""


def quiet_check(w,text,params):
    """The caller selects a condition, but the model cannot supply its own proof."""
    if not QUIET.search(text) or re.search('不(?:要|用|必|需要)静默|不要不|必须回复|也要回复|也请回复',text):
        raise ValueError('仅在用户明确要求正常时静默的检查中使用。')
    valid_target(w,**params)
    if params['expected'] not in ('running','stopped'):
        raise ValueError('请指定要核实的状态。')
    current=stored(w).get(subject(params['host'],params['name']))
    if current and current['kind']==params['kind']:
        saved=info(w,current)
        if saved['status']=='mismatch':raise AlertRequired(description(saved))
    if current and (current['kind']!=params['kind'] or current['expected']!=params['expected']):
        raise ValueError('检查条件与已保存的规则不符，请告知用户。')
    row=info(w,params)
    if row['status']=='mismatch':raise AlertRequired(description(row))
    if row['status']!='match':raise ValueError('状态异常或证据不足，不可静默。'+description(row))
    return description(row)
