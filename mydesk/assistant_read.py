"""Build a minimal read-only model context for a single requested MyDesk source."""
import asyncio
import re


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
