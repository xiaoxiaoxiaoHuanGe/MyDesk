"""Personal event rules. Match in the ingest transaction, deliver in the desk tick."""
import hashlib
import json
import re
from datetime import datetime, timedelta
from uuid import uuid4
from zoneinfo import ZoneInfo

from .domain import instant, stamp, text_field

PERIODS = ('morning', 'afternoon', 'evening')
OPTIONS = dict(event=('inbox', 'sms', 'mail'), action=('remind', 'notify'),
               timing=('now', 'delay', 'today', 'tomorrow'), frequency=('once', 'every'))
FIELDS = set(OPTIONS) | {'source', 'keyword', 'exclude', 'title', 'minutes', 'clock', 'immediate_after'}
STATES = {'waiting':'等待触发', 'paused':'已暂停', 'queued':'已匹配', 'done':'已完成', 'cancelled':'已取消'}


async def request(runtime, op, **fields):
    from .steward_link import DeskTools, RemoteDesk
    if isinstance(runtime, RemoteDesk):
        return await runtime.call(op, **fields)
    return await DeskTools(runtime)(dict(op=op, **fields))


def clock(value, prefs):
    value = prefs.get(value, value)
    if not isinstance(value, str) or not re.fullmatch(r'(?:[01]\d|2[0-3]):[0-5]\d', value):
        raise ValueError('请明确时间 HH:MM，或先设置对应的个人时间偏好')
    return value


def validate(rule, prefs):
    for k, choices in OPTIONS.items():
        if rule.get(k) not in choices:
            raise ValueError('请核对事件、动作、时间方式和执行次数')
    rule['title'] = text_field(rule.get('title'), '任务内容', 200)
    for key in ('keyword', 'exclude', 'source'):
        if key in rule:
            rule[key] = text_field(rule[key], '匹配条件', 100)
            if key != 'source' and any(not part.strip() for part in rule[key].split('|')):
                raise ValueError('匹配词不能为空')
    if not (rule.get('keyword') or rule.get('source')):
        raise ValueError('请提供明确来源或匹配词')
    timing = rule['timing']
    if timing == 'delay':
        n = rule.get('minutes')
        if type(n) is not int or not 1 <= n <= 525600:
            raise ValueError('请输入有效延迟分钟数')
    elif 'minutes' in rule:
        raise ValueError('仅延迟执行可使用分钟数')
    if timing in ('today','tomorrow'):
        rule['clock'] = clock(rule.get('clock'), prefs)
    elif 'clock' in rule:
        raise ValueError('仅当天或次日可指定时刻')
    if 'immediate_after' in rule:
        rule['immediate_after'] = clock(rule['immediate_after'], prefs)
        if timing != 'today' or rule['immediate_after'] > rule['clock']:
            raise ValueError('立即执行的分界时间应不晚于当天目标时间')
    return rule


def due(rule, received, zone):
    received = instant(received)
    mode = rule['timing']
    if mode == 'now':
        return received
    if mode == 'delay':
        return received + timedelta(minutes=rule['minutes'])
    local = received.astimezone(ZoneInfo(zone))
    if mode == 'today' and local.strftime('%H:%M') >= rule.get('immediate_after', rule['clock']):
        return received
    date = local.date() + timedelta(days=int(mode == 'tomorrow'))
    target = datetime.combine(date, datetime.strptime(rule['clock'], '%H:%M').time(), local.tzinfo)
    return max(received, instant(target))


def describe(rule):
    event = dict(inbox='外部通知', sms='短信', mail='邮件')[rule['event']]
    parts = [event, rule.get('source','')]
    if rule.get('keyword'):
        parts.append('同时包含「'+rule['keyword'].replace('|','、')+'」')
    if rule.get('exclude'):
        parts.append('排除任一「'+rule['exclude'].replace('|','、')+'」')
    timing = dict(now='立即', delay=f"延迟 {rule.get('minutes')} 分钟",
                  today='当天 ', tomorrow='次日 ')[rule['timing']] + rule.get('clock','')
    if rule['timing']=='today':
        timing += '，达到 '+rule.get('immediate_after',rule['clock'])+' 后立即执行'
    parts.extend([timing, '仅下一次' if rule['frequency']=='once' else '每次',
                  ('提醒' if rule['action']=='remind' else '通知')+'「'+rule['title']+'」'])
    return ' · '.join(filter(None,parts))


class Conditions:
    def __init__(self, desk):
        self.desk = desk
        with desk.connect() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS condition_preferences(period TEXT PRIMARY KEY,clock TEXT);
                CREATE TABLE IF NOT EXISTS condition_tasks(
                    id TEXT PRIMARY KEY,rule TEXT,state TEXT,since TEXT,zone TEXT,revision INTEGER);
                CREATE TABLE IF NOT EXISTS condition_runs(
                    task TEXT,event TEXT,received TEXT,due TEXT,ready TEXT,result TEXT,finished TEXT,
                    attempts INTEGER DEFAULT 0,PRIMARY KEY(task,event));
                CREATE INDEX IF NOT EXISTS condition_ready ON condition_runs(ready) WHERE finished IS NULL;
                CREATE INDEX IF NOT EXISTS condition_history ON condition_runs(finished);
                CREATE TABLE IF NOT EXISTS condition_retention(id INTEGER PRIMARY KEY,cutoff TEXT);
            """)

    @staticmethod
    def prefs(db):
        return dict(db.execute('SELECT period,clock FROM condition_preferences'))

    def list(self, ident=None):
        with self.desk.connect() as db:
            db.execute('BEGIN')
            tasks = []
            for row in db.execute("""SELECT * FROM condition_tasks WHERE ? IS NULL OR id=?
                                    ORDER BY state IN ('done','cancelled'),rowid DESC LIMIT 50""",
                                  (ident,ident)):
                rule = json.loads(row['rule'])
                runs = db.execute("""SELECT received,due,result,finished,attempts,
                    CASE WHEN result='retry' THEN '等待重试' WHEN result='cancelled' THEN '已撤销'
                         WHEN finished IS NULL THEN '等待执行' ELSE '已交付工作台' END AS status
                    FROM condition_runs
                    WHERE task=? ORDER BY rowid DESC LIMIT 5""",(row['id'],))
                tasks.append(dict(dict(row),rule=rule,summary=describe(rule),status=STATES[row['state']],
                                  history=[dict(r) for r in runs]))
            return dict(preferences=self.prefs(db),tasks=tasks)

    def manage(self, data, now, zone, preview=False, expected=None):
        op = data.get('operation')
        with self.desk.connect() as db:
            db.execute('BEGIN' if preview else 'BEGIN IMMEDIATE')
            prefs = self.prefs(db)
            if op == 'preference':
                period = data.get('period')
                if period not in PERIODS or set(data) != {'operation','clock','period'}:
                    raise ValueError('请指定早间、午后或晚间时间偏好')
                value = clock(data['clock'], {})
                if not preview:
                    db.execute('INSERT OR REPLACE INTO condition_preferences VALUES (?,?)',(period,value))
                return dict(summary='新任务时间偏好 · '+dict(morning='早间',afternoon='午后',evening='晚间')[period]+' '+value)
            if set(data) - FIELDS - {'operation','id','revision'}:
                raise ValueError('条件参数无效')
            changes = {k:v for k,v in data.items() if k in FIELDS}
            ident = data.get('id')
            if op == 'create':
                if ident or 'revision' in data:
                    raise ValueError('新任务无需指定编号')
                if db.execute("SELECT count(*) FROM condition_tasks WHERE state IN ('waiting','paused','queued')").fetchone()[0]>=50:
                    raise ValueError('最多保留 50 条活动条件任务')
                ident, state, rev = uuid4().hex, 'waiting', 1
                rule = dict(frequency='once', action='remind', timing='now')
                verb = '新增'
            else:
                row = db.execute('SELECT * FROM condition_tasks WHERE id=?',(ident,)).fetchone()
                if not row or row['state'] not in ('waiting','paused','queued') or data.get('revision',row['revision']) != row['revision']:
                    raise ValueError('任务已变化或已结束，请重新查询')
                rule, state, rev = json.loads(row['rule']), row['state'], row['revision']+1
                if op != 'edit' and changes:
                    raise ValueError('请将修改和状态操作分开')
                if op == 'cancel':
                    state, verb = 'cancelled','取消'
                elif op == 'pause' and state=='waiting':
                    state, verb = 'paused','暂停'
                elif op == 'resume' and state=='paused':
                    state, verb = 'waiting','恢复'
                elif op == 'edit' and changes and state!='queued':
                    verb = '修改'
                    if 'timing' in changes and changes['timing'] != rule['timing']:
                        for key in ('minutes','clock','immediate_after'):
                            rule.pop(key,None)
                    for key in ('keyword','source','exclude','immediate_after'):
                        if changes.get(key) == '':
                            changes.pop(key)
                            rule.pop(key,None)
                else:
                    raise ValueError('当前状态不支持此操作')
            rule.update(changes)
            validate(rule,prefs)
            body = json.dumps(rule,sort_keys=True,ensure_ascii=False)
            if db.execute("""SELECT 1 FROM condition_tasks WHERE id<>? AND rule=?
                             AND state IN ('waiting','queued','paused')""",(ident,body)).fetchone():
                raise ValueError('已有相同条件任务，请查询后管理')
            summary = verb+'条件任务 · '+describe(rule)+' · '+zone
            pending = db.execute('SELECT count(*) FROM condition_runs WHERE task=? AND finished IS NULL',(ident,)).fetchone()[0]
            if pending:
                summary += f'，撤销 {pending} 项尚未投递的动作'
            if expected is not None and expected != summary:
                raise ValueError('任务或偏好已变化，请重新核对')
            if not preview:
                db.execute('INSERT OR REPLACE INTO condition_tasks VALUES (?,?,?,?,?,?)',
                           (ident,body,state,stamp(now),zone,rev))
                db.execute("UPDATE condition_runs SET result='cancelled',finished=? WHERE task=? AND finished IS NULL",
                           (stamp(now),ident))
            return dict(id=ident,revision=rev,summary=summary,rule=rule,state=state)

    @staticmethod
    def capture(db, event, key, sources, text, received):
        for row in db.execute("SELECT * FROM condition_tasks WHERE state='waiting'").fetchall():
            rule = json.loads(row['rule'])
            if rule['event'] != event and not (event=='sms' and rule['event']=='inbox'):
                continue
            if stamp(received) < row['since'] or (event=='mail' and stamp(received)==row['since']):
                continue
            if rule.get('source') and rule['source'].casefold() not in {s.casefold() for s in sources if s}:
                continue
            folded = text.casefold()
            if any(word.strip().casefold() not in folded for word in rule.get('keyword','').split('|')):
                continue
            if rule.get('exclude') and any(word.strip().casefold() in folded for word in rule['exclude'].split('|')):
                continue
            when = stamp(due(rule,received,row['zone']))
            ready = when if rule['action']=='notify' else stamp(received)
            added = db.execute("""INSERT OR IGNORE INTO condition_runs(task,event,received,due,ready)
                                VALUES(?,?,?,?,?)""",(row['id'],key,stamp(received),when,ready)).rowcount
            if added and rule['frequency']=='once':
                db.execute("UPDATE condition_tasks SET state='queued',revision=revision+1 WHERE id=?",(row['id'],))

    @staticmethod
    def prune(db, cutoff):
        # Never replay old IMAP headers after expiring the corresponding deduplication keys.
        db.execute("""INSERT INTO condition_retention VALUES (1,?)
                    ON CONFLICT(id) DO UPDATE SET cutoff=max(cutoff,excluded.cutoff)""",(cutoff,))
        db.execute('DELETE FROM condition_runs WHERE finished<?',(cutoff,))
        db.execute("""DELETE FROM condition_tasks WHERE state IN ('done','cancelled') AND since<?
                    AND NOT EXISTS (SELECT 1 FROM condition_runs WHERE task=condition_tasks.id)""",(cutoff,))

    def watches_mail(self):
        with self.desk.connect() as db:
            return any(json.loads(r[0])['event']=='mail' for r in
                       db.execute("SELECT rule FROM condition_tasks WHERE state='waiting'"))

    @classmethod
    def mail(cls, db, feed, now):
        if not db.execute("SELECT 1 FROM condition_tasks WHERE state='waiting'").fetchone():
            return
        cutoff = db.execute('SELECT cutoff FROM condition_retention WHERE id=1').fetchone()
        events = []
        for account in feed.get('accounts') or [feed]:
            for item in account.get('condition_headers',account.get('items',[])):
                try:
                    when = instant(item.get('received_at'))
                except (ValueError,TypeError,OverflowError):
                    continue
                if not item.get('id') or when>instant(now) or (cutoff and stamp(when)<cutoff[0]):
                    continue
                key = json.dumps([account.get('id'),account.get('username'),item.get('uidvalidity'),item['id']])
                sources = [account.get('name'),account.get('username'),item.get('sender'),item.get('sender_address')]
                events.append((when,key,sources,str(item.get('sender'))+' '+str(item.get('subject'))))
        for when,key,sources,text in sorted(events,key=lambda e:e[0]):
            cls.capture(db,'mail',hashlib.sha256(key.encode()).hexdigest(),sources,text,when)

    def run(self, now):
        at = stamp(now)
        with self.desk.connect() as db:
            query = 'SELECT rowid FROM condition_runs WHERE finished IS NULL AND ready<=? ORDER BY ready,rowid LIMIT 100'
            for item in db.execute(query,(at,)).fetchall():
                db.execute('BEGIN IMMEDIATE')
                row = db.execute("""SELECT r.*,t.rule FROM condition_runs r JOIN condition_tasks t ON r.task=t.id
                                  WHERE r.rowid=? AND r.finished IS NULL AND r.ready<=?""",(item[0],at)).fetchone()
                if not row:
                    db.rollback()
                    continue
                try:
                    rule = json.loads(row['rule'])
                    ident = uuid4().hex
                    if rule['action']=='remind':
                        db.execute("""INSERT INTO reminders(id,title,remind_at,status,created_at,revision)
                                   VALUES(?,?,?,'pending',?,?)""",(ident,rule['title'],row['due'],at,uuid4().hex))
                    else:
                        db.execute("""INSERT INTO inbox_messages(id,source_id,source_name,title,body,msg_type,received_at)
                                  VALUES(?,?,'MyAgent',?,?,'text',?)""",
                                  (ident,'00000000000000000000000000000001',rule['title'][:100],rule['title'],at))
                        db.execute('INSERT INTO inbox_dispatch VALUES (?,?,NULL)',(ident,at))
                    db.execute('UPDATE condition_runs SET result=?,finished=? WHERE rowid=?',(ident,at,item[0]))
                    db.execute("UPDATE condition_tasks SET state='done' WHERE id=? AND state='queued'",(row['task'],))
                    db.commit()
                except Exception:
                    db.rollback()
                    retry = now+timedelta(seconds=min(900,15*2**min(6,row['attempts'])))
                    db.execute("""UPDATE condition_runs SET attempts=attempts+1,ready=?,result='retry'
                               WHERE rowid=? AND finished IS NULL""",(stamp(retry),item[0]))
                    db.commit()
