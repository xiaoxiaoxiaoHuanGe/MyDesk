"""Authenticated conversation shortcuts that still work if the model budget is exhausted.

Only an unambiguous, standalone first-party request may take the direct path.
The general assistant can propose other phrasings via assistant_limits for phone review.
"""
from __future__ import annotations

import re

from .steward import TIME

CONTROL_HINT = '可直接输入“今天临时增加 50 次调用额度”或“把每日调用上限改为 300 次”。'
_CUES = re.compile(r'如果|假设|举例|不要|不想|先别|暂不|别改|模拟|能否|可以吗|怎么|如何|是否|需不需要|请问|看看能|只是|不需要|没有|请确认|不要|不改|[“”「」‘’"？?]')
_PREFIX = r'^(?:麻烦|请你|请|帮忙|帮我|给我|把我的|将我的|把这个|把我|把|将|让|我的|这个|一下|myagent){0,8}+'
_BUDGET = r'(?:(?:模型|请求|调用|API|的|每日|每天|次数|额度|预算|限额|上限|限制|总)+)'
_N = r'[0-9一二三四五六七八九十零两百千万〇]+'
_T = r'(?:(?:凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜间|夜里)?'+_N+r'(?:[:：点时](?:'+_N+r'|半)?分?)?)'
_DELTA = r'(?:临时|额外|只|再|先|暂时|单独|多|帮我|给我|把)*'
_SET = r'(?:调高到|调低到|调整到|设置到|改为|改成|设置成|设为|设成|改到|变更为|调整为|设置为|提高到|增加到|降低到|降到|提到|加到|调到|设定为|设置|设到|调整至|提高至|改至)'
_WINDOW = r'(?:夜间|通知|我的|晚间|消息|每天|每日|晚上|的)*(?:静默|免打扰|勿扰)(?:时间段|时段|时间|模式)?'
_PROVIDER = re.compile(r'(?:增加|添加|接入|配置|新增|连接|新建|加入|对接|绑定).{0,42}(?:模型厂商|供应商|模型服务|厂商|服务商|大模型|模型接口|模型API)|(?:新模型|新厂商|新模型服务|新的模型|模型厂商|模型服务商).{0,16}(?:添加|接入|配置|对接)', re.I)


def _number(s):
    if s.isdecimal():
        return int(s)
    total = tmp = 0
    digits = '零一二三四五六七八九'
    for c in s.replace('两','二').replace('〇','零'):
        if c in digits:
            tmp = tmp*10 + digits.index(c)
        elif c in '十百千万':
            total += (tmp or 1) * {'十':10,'百':100,'千':1000,'万':10000}[c]
            tmp = 0
        else:
            raise ValueError('请使用数字填写次数或时间')
    return total + tmp


def _clock(part):
    m = re.fullmatch(r'(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜间|夜里)?('+_N+r')(?:[:：点时]('+_N+r'|半)?分?)?',part)
    if not m:
        raise ValueError('请使用 24 小时时间')
    hour = _number(m[2])
    minute = 30 if m[3]=='半' else _number(m[3] or '0')
    if m[1] in ('下午','晚上','夜里','夜间','中午','傍晚') and hour<12:
        hour += 12
    if m[1] in ('凌晨','夜间','晚上','夜里') and hour==12 and _number(m[2])==12:
        hour = 0
    return f'{hour:02}:{minute:02}'


def read(w):
    limit = w.daily_limit()
    return dict(limit=limit,used=w.usage(),remaining=max(0,limit-w.usage()),base_limit=w.cfg['budget'],
                quiet_start=w.cfg['quiet_start'],quiet_end=w.cfg['quiet_end'],
                zone=str(w.zone),alerts=w.get('notify_level','important'))


def describe(w, kind):
    data=read(w)
    if kind=='budget':
        hint='，次日恢复每天 %d 次'%data['base_limit'] if data['limit']!=data['base_limit'] else ''
        return '今日模型调用上限 %d 次，已用 %d 次，剩余 %d 次%s。'%(data['limit'],data['used'],data['remaining'],hint)
    if kind=='alerts':
        return '当前通知策略为'+('仅重要异常' if data['alerts']=='important' else '全部动态')+'。待核实签到不主动推送。'
    start,end=data['quiet_start'],data['quiet_end']
    if start==end:return '静默时段已关闭。'
    return '静默时段为 '+start+' 至 '+('次日 ' if end<start else '')+end+'（'+data['zone']+'）。个人提醒和紧急审批不受影响。'


def normalize(w, p):
    action=p.get('action')
    if action=='quiet':
        if set(p)!={'action','start','end'} or any(not isinstance(p[k],str) or not TIME.fullmatch(p[k]) for k in ('start','end')):
            raise ValueError('静默时间无效，请用 24 小时制，例如 23:00 到 07:00。')
        return dict(p)
    if action in ('budget','today','extra') and set(p)=={'action','value'}:
        value=p['value']
        if type(value) is int and 1<=value<=10000:
            if action=='extra':
                value+=w.daily_limit()
                action='today'
            if value<=10000:return dict(action=action,value=value)
    raise ValueError('模型每日上限应为 1 至 10000 次，未修改。')


def apply_limit(w, p):
    p=normalize(w,p)
    action=p['action']
    if action=='quiet':
        w.manage(dict(op='settings',quiet_start=p['start'],quiet_end=p['end']))
        fresh=w.get('settings',{})
        if fresh.get('quiet_start')!=p['start'] or fresh.get('quiet_end')!=p['end']:
            raise ValueError('未核实静默时间，请重新查询')
        return describe(w,'quiet')
    value=p['value']
    if action=='today':
        w.put('day_limit',dict(day=w.day(),value=value))
        w.event('settings','今日临时额度',f'今天的模型调用上限为 {value} 次。','已保存')
    else:
        w.manage(dict(op='settings',budget=value))
    if w.daily_limit()!=value or (action=='budget' and w.get('settings',{}).get('budget')!=value):
        raise ValueError('未核实额度，请重新查询')
    return describe(w,'budget')


def _direct(q):
    # Exact small set for requests that must not consume the last token.
    if _CUES.search(q):return
    s=re.sub(_PREFIX,'',q,flags=re.I)
    m=re.fullmatch(_WINDOW+r'(?:从|为|是|调整到|改为|改成|设定为|设为|设置为|设置成|设置|调整为|改到|调为|改)[从]?('+_T+r')(?:到|至|[-~—～])(?:第[二2]天|次日|明天)?('+_T+r')',s)
    if m:return dict(action='quiet',start=_clock(m[1]),end=_clock(m[2]))
    if re.fullmatch(r'(关闭|取消|停用)'+_WINDOW,s):
        return dict(action='quiet',start='00:00',end='00:00')
    today=bool(re.search(r'今天|今日|临时|当天|本日',s))
    s=re.sub(_PREFIX,'',re.sub('今天|今日|临时|当天|本日','',s),flags=re.I)
    if today:
        m=re.fullmatch(_DELTA+'(?:'+_BUDGET+')?'+_DELTA+r'(?:增加|追加|加|再加|多给|提高)('+_N+r')次?(?:'+_BUDGET+r')?',s,re.I)
        if m and re.search('额度|调用|请求|模型|上限|限额|API',q,re.I):
            return dict(action='extra',value=_number(m[1]))
    if not re.search('模型|调用|API|请求|(?:每日|每天)(?:限额|额度|上限)',s,re.I):return
    m=re.fullmatch('(?:'+_BUDGET+_SET+r'|'+_SET+_BUDGET+r'(?:为|到|成)?)(?:每天|每日)?('+_N+r')次?',s,re.I)
    if m:return dict(action='today' if today else 'budget',value=_number(m[1]))


def direct(w, text):
    from .assistant import _reply
    from .agent_four import apply_setting
    s=re.sub(r'[\s，,。！!]+','',text)
    if not s or len(s)>90:return
    q=s.rstrip('？?')
    if re.fullmatch(r'(?:请问|请|帮我|查询|查看|查一下|告诉我|看一下|当前|现在|我的|我|的|是|今天|今日|还|模型|调用|请求|每日|上限|次数|额度|用|了|多少|剩余|剩|次|有|几|可以|可|限制|能|个|每天|API|已经)++',q,re.I) and re.search(r'额度|调用|请求上限',q):
        return _reply(describe(w,'budget'))
    if re.fullmatch(r'(?:我的|我|请问|请|当前|查看|查询|查一下|帮我|现在|是|几点|什么时候|开始|结束|从|到|通知|的|每天|时间|时段|免打扰|勿扰|静默|什么|多少|设置的|晚间|模式|了|吗|开着)++',q) and re.search(r'免打扰|勿扰|静默',q):
        return _reply(describe(w,'quiet'))
    if re.fullmatch(r'(?:我的|我|请|当前|查看|查询|帮我|现在|的)*+通知策略(?:是什么)?',q):
        return _reply(describe(w,'alerts'))
    if re.fullmatch(r'(?:以后|请|帮我|只|仅|要|将|改为|设置为|推送|发送|重要|异常|的|通知|有|再|给我|消息|才|就|时)+',s) and re.search('重要异常',s) and re.search('只|仅',s) and re.search('推送|通知',s):
        apply_setting(w,dict(op='alerts',level='important'))
        return _reply(describe(w,'alerts'),changed=True)
    if _PROVIDER.search(s) and not _CUES.search(s):
        from .model_providers import proposal
        return dict(_reply('请在下面的连接卡片核对厂商域名并输入密钥。不要把密钥发送到对话。'),
                    provider_setup=proposal(text))
    try:
        p=_direct(s)
        if p:return _reply(apply_limit(w,p),changed=True)
    except ValueError as e:
        return _reply(str(e))
    return None
