"""Use the same reminder actions and revisions as the regular MyDesk UI."""
import asyncio
import re
from datetime import timedelta
from uuid import uuid4

from .domain import instant, parse_time, REMINDERS, stamp, text_field
from .reminder_repeat import decode, rule


def _repeat(route,local):
    if route.get('day_of_month') is None and not route.get('days'):
        return None
    time = route.get('time')
    clock = re.search(r'(?:^|T| )(\d{1,2}):(\d{2})',time or '') if isinstance(time,str) else None
    if not clock:
        raise ValueError('请说明重复提醒的时间')
    return rule(dict(hour=int(clock[1]),minute=int(clock[2]),timezone=str(local.tzinfo),
                     days=route.get('days') or [],day_of_month=route.get('day_of_month')))


def _reschedule(desk,row,when,now):
    """Change just this occurrence, keeping the original recurring calendar anchor."""
    with desk.connect() as db:
        db.execute('BEGIN IMMEDIATE')
        desk._roll_repeats(db,now)
        revision = uuid4().hex
        changed=db.execute("UPDATE reminders SET remind_at=?,status='snoozed',revision=?,notified_at=NULL "
                           "WHERE id=? AND revision=? AND status IN ('pending','snoozed')",
                           (stamp(when),revision,row['id'],row['revision']))
        if not changed.rowcount:
            raise ValueError('提醒已变化，请检查最新状态')
        return decode(db.execute(REMINDERS+' WHERE r.id=?',(row['id'],)).fetchone())


async def reminder_command(rt,store,turn,route,local):
    kind = route['action'].removeprefix('reminder_')
    ctx = turn['context']
    zone = str(local.tzinfo)
    if kind=='create':
        title = text_field(route.get('title') or '提醒','提醒内容',200)
        repeat = _repeat(route,local)
        when = '1分钟后' if repeat else text_field(route.get('time'),'提醒时间',60)
        parse_time(when,zone,local)
        await asyncio.to_thread(store.reserve,turn)
        result = await rt.command('reminder/create',dict(title=title,time=when,repeat=repeat,**({'nag_minutes':route['nag_minutes']} if route.get('nag_minutes') else {})),local)
    else:
        rows=(await rt.snapshot())['reminders']
        target=route.get('title')
        if target:
            matches=[r for r in rows if r['title']==target]
        elif re.search('刚才|这条|上一个|上一条|它|这个',turn['text']):
            matches=[r for r in rows if r['id']==ctx.get('reminder_id')]
        else:
            matches=[]
        if len(matches)!=1:
            return dict(reply='请指出要操作的唯一提醒名称。重名的提醒请直接在提醒列表中处理。',changed=False)
        row=matches[0]
        if 'expected_revision' in route and (route['expected_revision']!=row['revision'] or route.get('expected_id')!=row['id']):
            raise ValueError('提醒已变化，请重新核实')
        changes=dict(id=row['id'],revision=row['revision'])
        if kind=='update':
            repeat = _repeat(route,local)
            if row.get('repeat') and route.get('scope')=='once':
                repeat=None
            elif row.get('repeat') and route.get('scope')=='series' and not repeat:
                clock=re.search(r'(?:^|T| )(\d{1,2}):(\d{2})',route.get('time',''))
                if not clock:raise ValueError('请说明修改后的重复时间')
                repeat=rule(dict(row['repeat'],hour=int(clock[1]),minute=int(clock[2])))
            if repeat:
                await asyncio.to_thread(store.reserve,turn)
                result=await rt.command('reminder/repeat',dict(changes,repeat=repeat),local)
            else:
                minutes=route.get('minutes')
                if type(minutes) is int and 1<=minutes<=525600:
                    duration=timedelta(minutes=minutes)
                    when=instant(row['remind_at'])-duration if '提前' in turn['text'] else max(
                        instant(row['remind_at']),instant(local))+duration
                else:
                    value=text_field(route.get('time'),'提醒时间',60)
                    if re.fullmatch(r'\d{1,2}:\d{2}',value):
                        value=instant(row['remind_at']).astimezone(local.tzinfo).strftime('%Y-%m-%dT')+value.zfill(5)
                    when=parse_time(value,zone,local)
                if when<=local:
                    raise ValueError('调整后的提醒时间必须在未来')
                await asyncio.to_thread(store.reserve,turn)
                result=await rt.command('reminder/edit',dict(changes,patch=dict(time=stamp(when))),local)
        else:
            await asyncio.to_thread(store.reserve,turn)
            result=await rt.command('reminder/action',dict(changes,action=kind),local)
    ctx['reminder_id']=result['id']
    ctx['reminder_title']=result['title']
    ctx['reminder_at']=result['remind_at']
    verb={'create':'创建','update':'调整','complete':'完成','pause':'暂停','resume':'恢复','cancel':'取消'}[kind]
    reply=f"已{verb}提醒「{result['title']}」。"
    if kind in ('create','update','resume'):
        if kind=='update' and row.get('repeat'):
            reply+='已修改本次及以后。' if repeat else '仅调整本次，后续按原计划。'
        when=instant(result['remind_at']).astimezone(local.tzinfo)
        reply+=f'下次提醒时间为 {when:%Y-%m-%d %H:%M}。'
    if result.get('nag_minutes') and kind in ('create','resume','update'):reply+=f" 每 {result['nag_minutes']} 分钟提醒，直到完成。"
    return dict(reply=reply,changed=True)
