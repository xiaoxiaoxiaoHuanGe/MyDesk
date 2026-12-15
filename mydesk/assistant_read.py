"""Read-only MyDesk answers and minimal, single-source model contexts."""
import asyncio
import re

from .domain import ACTIVE, instant
from .reminder_repeat import next_time


# Match the entire question so actions, filters and unrelated sources stay with the router.
_ITEM = r'(?:事情|事儿?|事项|待办(?:事项|清单)?|提醒(?:事项)?|安排|行程|日程|任务|计划)'
_WHAT = r'(?:些什么|什么|哪些|啥|哪几件)'
_DO = r'(?:需要|应该|该|要|得)?(?:做|办|处理|完成|干)'
_TODAY = re.compile(
    r'(?:请问|麻烦|请)?(?:帮我|给我)?(?:看看|看一下|看下|查一下|查下|查看|查询|列出|告诉我)?'
    r'(?:我的?)?(?:今天|今日|今儿个?)(?:我的?|的)?(?:还|都)?'
    rf'(?:{_DO}{_WHAT}{_ITEM}?|(?:要|该|需要)?干嘛'
    rf'|(?:有没有|有|要)?{_WHAT}{_ITEM}?(?:需要我|要我|我|还?没有?)?{_DO}的?{_ITEM}?'
    rf'|有(?:没有)?(?:{_WHAT})?{_ITEM}'
    rf'|(?:{_DO}的)?{_ITEM}(?:有{_WHAT}|是什么)?'
    r')(?:吗|呢|啊|呀|吧|么)?'
)


def is_today_agenda(text):
    return _TODAY.fullmatch(re.sub(r'[\s，,。！？!?.]+', '', text)) is not None


def _occurrences(reminders, local):
    for row in reminders:
        if row['status'] not in ACTIVE:
            continue
        due = instant(row['remind_at'])
        repeat = row.get('repeat')
        if repeat:
            # A previous occurrence stays in the snapshot until the next alarm
            # fires. A snooze can bring both into today, but cannot outlive it.
            scheduled = instant(row.get('scheduled_at') or due)
            if scheduled.astimezone(local.tzinfo).date() < local.date():
                following = next_time(repeat, scheduled)
                yield following, row, False
                if due >= following:
                    continue
        yield due, row, row['status'] == 'snoozed'


def today_agenda(reminders, local):
    now = instant(local)
    items = []
    for due, row, snoozed in _occurrences(reminders, local):
        when = due.astimezone(local.tzinfo)
        if when.date() != local.date():
            continue
        notes = []
        if row.get('repeat'):
            notes.append('重复')
        if snoozed:
            notes.append('已延后')
        if due <= now:
            notes.append('已到时间，未完成')
        suffix = '（' + '，'.join(notes) + '）' if notes else ''
        title = ' '.join(row['title'].splitlines())
        items.append((due, f'{when:%H:%M}  {title}{suffix}'))
    if not items:
        return '今天没有待办提醒。'
    lines = [f'今天有 {len(items)} 条待办提醒。']
    lines.extend(line for _, line in sorted(items))
    return '\n'.join(lines)


def _only(item, *fields):
    return {key:item[key] for key in fields if key in item}


async def _mail(rt, feed):
    async def item(row):
        data = _only(row,'subject','sender','received_at','account_name','unread')
        try:
            uid = row['id'].rsplit(':',1)[1]
            detail = await rt.mail_detail(row['account_id'],uid)
            data['body'] = detail['body'][:6000]
            data['truncated'] = bool(detail.get('truncated')) or len(detail['body'])>6000
        except Exception:
            # Missing/obsolete UIDs and provider failures still leave a useful subject.
            data['body_unavailable'] = True
        return data

    latest = feed.get('data',{})
    rows = latest.get('items',[])[:3]
    letters = await asyncio.gather(*(item(row) for row in rows))
    return dict(updated_at=feed.get('updated_at'), stale=feed.get('stale'), items=letters,
                **_only(latest,'unread','unread_complete','error'))


async def read_source(rt, turn, source, ip):
    intent = turn['text']
    prior = turn['context'].get('source')
    if source=='ip':
        if not isinstance(ip,str) or not ip.strip():
            return {'status':'手机尚未提供 IP 检测结果，请刷新手机出口 IP 再试'}
        return {'phone_exits':ip.strip()[:1000]}
    if source=='mail' and prior!='mail' and not re.search('邮件|邮箱|mail',intent,re.I):
        return None
    if source=='inbox' and prior!='inbox' and not re.search('通知|收件箱|短信|消息|验证码',intent):
        return None
    if source in ('servers','network','tasks') and re.search('刷新|重新检测|重新检查|同步一下',intent):
        snapshot = await rt.command('sync/all',{})
    else:
        snapshot = await rt.snapshot()
    feeds = snapshot['feeds']
    if source=='mail':
        return await _mail(rt,feeds.get('mail',{}))
    if source=='inbox':
        inbox=snapshot['inbox']
        return dict(unread=inbox['unread'],items=[_only(row,'source_name','received_at','summary','read_at')
                                                  for row in inbox['recent'][:3]])
    if source=='steps':
        plan=snapshot['wxstep_plan']
        return dict(settings=_only(plan['settings'],'start','target','daily','start_time'),
                    current=_only(plan.get('run') or {},'name','status','params','last_success','next_steps',
                                  'started_at','next_at','last_success_at','success_count','ended_at'),
                    latest=_only(snapshot.get('wxstep') or {},'steps','status','created_at'))
    if source=='reminders':
        return [_only(r,'title','remind_at','status','repeat') for r in snapshot['reminders'][:60]]
    if source=='tasks':
        tasks=[_only(t,'task_name','status','message','timestamp') for t in snapshot['tasks'][:80]]
        for task in tasks:
            task['message']=str(task.get('message',''))[:320]
        return tasks
    if source=='servers':
        feed=feeds.get('servers',{})
        items=feed.get('data',{}).get('items',[])
        return dict(updated_at=feed.get('updated_at'),stale=feed.get('stale'),
                    items=[_only(r,'name','status','cpu','ram','disk','load','network','uptime',
                                 'updated_at','retrying','error') for r in items[:40]])
    if source=='network':
        feed=feeds.get('network',{})
        data=feed.get('data',{})
        return dict(updated_at=feed.get('updated_at'),stale=feed.get('stale'),online=data.get('online'),
                    nodes=[_only(n,'name','online','latency_ms') for n in data.get('nodes',[])[:50]])
    if source=='overview':
        return dict(attention=[_only(i,'kind','title') for i in snapshot['attention'][:60]],
                    unread_mail=feeds.get('mail',{}).get('data',{}).get('unread'),
                    unread_inbox=snapshot['inbox']['unread'])
    return None
