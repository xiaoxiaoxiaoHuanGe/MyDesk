"""Persistent observations, budgets, incidents and explicitly scoped recovery decisions."""
import hashlib
import hmac
import json
import re
import sqlite3
from pathlib import Path
import time
from datetime import datetime, timezone
from uuid import uuid4
from zoneinfo import ZoneInfo

DEFAULTS = dict(paused=False, brief=False, brief_time='08:00', quiet_start='22:00',
                quiet_end='08:00', budget=120)
NAMES = {'beijing':'北京服务器','la':'洛杉矶服务器'}
TIME = re.compile(r'(?:[01][0-9]|2[0-3]):[0-5][0-9]')
SERVICE = re.compile(r'[a-zA-Z0-9_.@-]{1,90}\.service')
SENSITIVE = re.compile(r'(?i)cookie|bearer |password|api[_-]?key|token|secret|sk-proj-|ghp_|github_pat_|/hook/|验证码|密码|私钥')
def stamp(t):
    return datetime.fromtimestamp(t,timezone.utc).isoformat(timespec='seconds')

def enc(data):
    return json.dumps(data,ensure_ascii=False,allow_nan=False,separators=(',',':'))

def redact(value):
    if isinstance(value,dict):
        return {k:redact(v) for k,v in value.items() if not SENSITIVE.search(k)}
    if isinstance(value,list):
        return [redact(x) for x in value[:180]]
    if isinstance(value,str):
        return '已脱敏' if SENSITIVE.search(value) else value[:240]
    return value

def detail_of(sample):
    m=sample['metrics']
    summary=' · '.join(f'{name} {m[key]:.1f}%' for key,name in
                     [('cpu','CPU'),('ram','内存'),('disk','磁盘')] if isinstance(m.get(key),(float,int)))
    lines=[]
    for group,label in [('sites','站点'),('services','服务')]:
        for row in sample.get(group,[]):
            status={'up':'正常','down':'异常','unknown':'待核实'}.get(row.get('status'),'待核实')
            if row.get('expected') in ('stopped','running') and row.get('actual'):
                status+=(' · 应停止' if row['expected']=='stopped' else ' · 应运行')+' · '+row['actual']
            extras=[]
            for k,suffix in [('latency_ms',' ms'),('days_left',' 天到期'),('version',''),('cpu','% CPU'),('restarts',' 次重启')]:
                if row.get(k) is not None:extras.append(str(row[k])+suffix)
            if row.get('memory_bytes'):extras.append(f"{row['memory_bytes']/1048576:.1f} MB")
            if row.get('errors'):extras.append('近期错误 '+str(sum(row['errors'].values()))+' 条')
            lines.append(f"{label} · {row['name']}  {status} "+' / '.join(extras))
    if sample.get('inventory_status')=='stale':lines.append('服务采集已过期，等待本机采集恢复。')
    if sample.get('gaps'):lines.append('暂缺采样 · '+'、'.join(sample['gaps']))
    for label,b in sample.get('backups',{}).items():
        lines.append('备份 · '+label+('  正常' if b['ok'] else '  待核实'))
    return summary or '暂无资源采样','\n'.join(lines)

class Watch:
    def __init__(self,path,tokens,clock=time.time,zone='Asia/Shanghai'):
        self.path,self.tokens,self.clock=path,tokens,clock
        self.zone=ZoneInfo(zone)
        self.db=sqlite3.connect(path/'watch.sqlite3',isolation_level=None)
        self.db.row_factory=sqlite3.Row
        self.db.executescript("""
        PRAGMA journal_mode=WAL;
        CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY,v TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS samples(host TEXT,t INTEGER,body TEXT,PRIMARY KEY(host,t));
        CREATE TABLE IF NOT EXISTS hours(host TEXT,t INTEGER,body TEXT,PRIMARY KEY(host,t));
        CREATE TABLE IF NOT EXISTS usage(day TEXT PRIMARY KEY,n INTEGER);
        CREATE TABLE IF NOT EXISTS events(id TEXT PRIMARY KEY,subject TEXT,created INTEGER,t INTEGER,
          title TEXT,detail TEXT,status TEXT,approval INTEGER,active INTEGER,notify INTEGER,action TEXT,url TEXT);
        CREATE UNIQUE INDEX IF NOT EXISTS current_incident ON events(subject) WHERE active=1;
        CREATE TABLE IF NOT EXISTS sent(id TEXT PRIMARY KEY,t INTEGER);
        CREATE TABLE IF NOT EXISTS archive_queue(k TEXT PRIMARY KEY,t INTEGER);
        CREATE TABLE IF NOT EXISTS memory(id TEXT PRIMARY KEY,body TEXT);
        """)
        from .conversation_memory import setup
        setup(self.db)
        self.cfg={**DEFAULTS,**self.get('settings',{})}

    def get(self,key,default=None):
        row=self.db.execute('SELECT v FROM kv WHERE k=?',(key,)).fetchone()
        return json.loads(row[0]) if row else default

    def put(self,key,value):
        self.db.execute('INSERT OR REPLACE INTO kv VALUES (?,?)',(key,enc(value)))

    def now(self):
        return int(self.clock())

    def local(self):
        return datetime.fromtimestamp(self.clock(),self.zone)

    def day(self):
        return self.local().date().isoformat()

    def usage(self):
        row=self.db.execute('SELECT n FROM usage WHERE day=?',(self.day(),)).fetchone()
        return row[0] if row else 0

    def daily_limit(self):
        override = self.get('day_limit',{})
        if override.get('day') == self.day():
            return override['value']
        return self.cfg['budget']

    def consume(self):
        if self.usage()>=self.daily_limit():
            from .assistant_controls import CONTROL_HINT
            raise ValueError('今日模型请求已达上限，监控仍在运行。'+CONTROL_HINT)
        self.db.execute('INSERT INTO usage VALUES (?,1) ON CONFLICT(day) DO UPDATE SET n=n+1',(self.day(),))

    def latest(self,host):
        row=self.db.execute('SELECT t,body FROM samples WHERE host=? ORDER BY t DESC LIMIT 1',(host,)).fetchone()
        return (row[0],json.loads(row[1])) if row else (0,{})

    def evaluated(self,host):
        from .service_expectations import projected
        t,body=self.latest(host)
        return t,projected(self,host,t,body)

    def monitor(self):
        # Keep the metrics in the existing server feed. Only this private, user-scoped
        # request needs the structured inventory for a drill-down.
        hosts=[]
        for host in self.tokens:
            t,sample=self.evaluated(host)
            fresh=bool(t and 0 <= self.now()-t < 210)
            services=[]
            for group in ('services','sites'):
                for item in sample.get(group,[]):
                    mark=item.get('status','unknown')
                    expected=item.get('expected','')
                    kind=item.get('kind') or ('site' if group=='sites' else 'service')
                    row=dict(name=item['name'],kind=kind,status=mark if fresh else 'unknown',
                             expected=expected,actual=item.get('actual','') if fresh else '')
                    if fresh and group=='sites' and type(item.get('days_left')) in (float,int):
                        row['days_left']=item['days_left']
                    if fresh and item.get('state'):row['state']=str(item['state'])[:40]
                    services.append(row)
            hosts.append(dict(id=host,name=NAMES.get(host,host),fresh=fresh,
                updated_at=stamp(t) if t else '',inventory=sample.get('inventory_status',''),services=services))
        return dict(online=True,hosts=hosts)

    def workbench(self):
        from .autopilot import key
        rows=self.db.execute("""SELECT * FROM events WHERE (active=1 AND
            (subject NOT LIKE 'github.%' OR (status='等待授权' AND url<>'')))
            OR (subject LIKE 'decision:%' AND status='待确认')
            ORDER BY CASE WHEN approval=1 OR subject LIKE 'decision:%' THEN 0 ELSE 1 END,t DESC LIMIT 12""")
        result=[]
        for row in rows:
            target=row['subject']
            chat=target.startswith('decision:')
            entry=dict(id=row['id'],title=row['title'],detail=row['detail'],status=row['status'],
                       notification_key=key(row),route='chat' if chat else 'event',
                       urgent=bool(chat or row['approval']))
            if target.startswith('github.'):entry['task_id']=target
            if target.startswith('offline:'):entry['host']=target.partition(':')[2]
            result.append(entry)
        return result

    def hosts(self):
        out=[]
        for host in self.tokens:
            t,sample=self.evaluated(host)
            summary,detail=detail_of(sample) if t else ('等待首次上报','')
            status='up' if t and self.now()-t<210 else 'stale'
            out.append(dict(id=host,name=NAMES.get(host,host),summary=summary,detail=detail,
                            status=status,updated_at=stamp(t) if t else ''))
        return out

    def history(self,host,since,until):
        out={}
        for row in self.db.execute('SELECT body FROM hours WHERE host=? AND t>=? AND t<? ORDER BY t',
                (host,since//3600*3600,until)):
            for key,values in json.loads(row[0]).items():
                if key not in out:out[key]=values
                else:
                    record=out[key]
                    if values['peak']>record['peak']:record.update(peak=values['peak'],at=values['at'])
                    record.update(last=values['last'],end=values['end'],count=values['count']+record['count'])
        return out

    def aggregate(self,host,since,until):
        rows=self.db.execute('SELECT t,body FROM samples WHERE host=? AND t>=? AND t<? ORDER BY t',
                             (host,since,until))
        out={}
        for row in rows:
            m=json.loads(row[1])['metrics']
            for key in ('cpu','ram','disk'):
                v=m.get(key)
                if not isinstance(v,(float,int)):continue
                d=out.setdefault(key,dict(first=v,peak=v,at=stamp(row[0]),count=0,start=stamp(row[0])))
                d.update(last=v,count=d['count']+1,end=stamp(row[0]))
                if v>d['peak']:d.update(peak=v,at=stamp(row[0]))
        return out

    def policies(self):
        from .service_expectations import stored
        rules=stored(self)
        rows=[]
        if (self.path/'maintenance.installed').is_file():
            rows.append(dict(id='cleanup.beijing',name='北京服务器 · 磁盘自动清理',available=True,
                detail='保留 3 份升级备份和 3 版安装包。每日轮转日志，每周清理超过 14 天的构建缓存，磁盘达到 90% 时提前处理。'))
        for host in self.tokens:
            t,s=self.latest(host)
            for service in s.get('allowed_services',[]):
                key='service.'+host+'.'+service
                if rules.get(key,{}).get('expected')=='stopped':continue
                rows.append(dict(id=key,name=NAMES.get(host,host)+' · '+service,
                       detail='连续三分钟检测失败后尝试恢复一次，半小时内不重复。',available=self.now()-t<210))
        for task in self.get('tasks',[]):
            rows.append(dict(id=task['id'],name=task['name'],detail=task['detail']+
                    (' · 仅对已核实可安全重复的签到自动重试' if task['available'] else ' · 仅观察，未满足自动重跑条件'),
                    available=bool(task['available'])))
        for row in rows:row['enabled']=bool(self.get('allow:'+row['id'],False))
        return rows

    def event(self,subject,title,detail,status,*,active=False,approval=False,notify=False,action=None,url=''):
        old=self.current(subject)
        now=self.now()
        from .agent_four import permit
        notify=bool(notify and permit(self,subject,status,approval))
        if old and old['approval'] and not approval:
            from .autopilot import settle
            settle(self,old,status)
        if old and old['status']==status and not approval and subject.startswith(('github.','service.','site.','offline:')):
            notify=bool(old['notify'])
        eid=old['id'] if old else uuid4().hex
        self.db.execute('INSERT OR REPLACE INTO events VALUES (?,?,?,?,?,?,?,?,?,?,?,?)',
               (eid,subject,old['created'] if old else now,now,title[:144],detail[:2500],status,
                approval,active,notify,enc(action or {}),url))
        return eid

    def current(self,key):
        return self.db.execute('SELECT * FROM events WHERE active=1 AND subject=?',(key,)).fetchone()

    def events(self,limit=80):
        return [dict(id=r['id'],title=r['title'],detail=r['detail'],status=r['status'],
                     approval=bool(r['approval']),url=r['url'],created_at=stamp(r['t']))
                for r in self.db.execute('SELECT * FROM events ORDER BY active DESC,t DESC,rowid DESC LIMIT ?',(limit,))]

    def resolve(self,key,detail):
        r=self.current(key)
        if r:self.event(key,r['title'],detail,'已恢复',notify=True)

    def manage(self,data):
        from .service_expectations import change,listing
        from . import conversation_memory
        op=data.get('op','status')
        if op=='monitor':return self.monitor()
        ident=data.get('id')
        message='' if op=='status' else '已保存'
        if op=='service_expectation':
            message=change(self,data)
        elif op=='settings':
            updates={k:data[k] for k in DEFAULTS if k in data}
            for k,v in updates.items():
                if type(v)!=type(DEFAULTS[k]) or (type(v)==str and not TIME.fullmatch(v)):
                    raise ValueError('请检查时间和开关设置')
                if k=='budget' and not 1<=v<=10000:raise ValueError('每日请求上限为 1 至 10000 次')
            if 'budget' in updates:self.put('day_limit',{})
            self.cfg.update(updates)
            self.put('settings',self.cfg)
            if self.cfg['paused']:
                from .autopilot import settle
                for r in self.db.execute("SELECT * FROM events WHERE approval=1").fetchall():settle(self,r,'已暂停')
                self.db.execute("UPDATE events SET status='已暂停',active=0,approval=0,notify=0 WHERE status='待派发' OR approval=1")
            self.event('settings','值守设置已更新','、'.join({'paused':'自动处理','brief':'每日简报','brief_time':'简报时间',
                'quiet_start':'静默起始','quiet_end':'静默结束','budget':'调用上限'}[k] for k in updates),'已保存')
        elif op in ('remember','edit_memory','forget','memory_enabled'):
            conversation_memory.change(self,data)
        elif op=='policy':
            item=next((r for r in self.policies() if r['id']==ident),None)
            enabled=data.get('enabled')
            if type(enabled)!=bool or not item or (enabled and not item['available']):
                raise ValueError('该项目暂不支持自动操作')
            self.put('allow:'+ident,enabled)
            if not enabled:
                self.db.execute("UPDATE events SET active=0,status='授权已撤销',approval=0 WHERE subject=? AND status='待派发'",(ident,))
            self.event('policy',item['name'],'自动恢复权限变更','已允许' if enabled else '已停用')
        elif op in ('approve','reject'):
            if op=='approve' and self.get('mode')=='observe':raise ValueError('观察模式不执行变更')
            row=self.db.execute('SELECT * FROM events WHERE id=? AND approval=1 AND active=1',(ident,)).fetchone()
            if not row or (op=='approve' and (self.now()-row['t']>900 or self.cfg['paused'])):
                raise ValueError('该请求已过期、已处理或自动操作已暂停')
            from .autopilot import settle
            settle(self,row,'已批准' if op=='approve' else '已拒绝')
            self.db.execute('UPDATE events SET approval=0,status=?,t=?,notify=0 WHERE id=?',
                        ('待派发' if op=='approve' else '已拒绝',self.now(),ident))
        elif op!='status':
            raise ValueError('不支持的管理操作')
        if op in ('settings','policy'):self.maintenance_flag()
        policies=self.policies()
        mode='已暂停' if self.cfg['paused'] else ('值守中' if any(x['enabled'] and x['available'] for x in policies) else '仅观察')
        return dict(**self.cfg,online=True,mode=mode,updated_at=stamp(self.now()),usage=self.usage(),
                    events=self.events(),hosts=self.hosts(),policies=policies,
                    memories=conversation_memory.listing(self),memory_enabled=self.get('memory_enabled',True),
                    tools=['两地巡检','网站与证书','服务与容器','故障记录','任务诊断','日程与邮件','微信步数','每日简报'],
                    service_rules=listing(self),message=message)

    def report(self,token,data):
        host=data.get('id')
        ts=data.get('timestamp')
        if (not isinstance(host,str) or host not in self.tokens or not token or not token.isascii()
            or not hmac.compare_digest(self.tokens[host],token) or type(ts)!=int or abs(ts-self.now())>150
            or ts<=self.get('seq:'+host,0)):
            raise ValueError('节点验证失败')
        if not isinstance(data.get('metrics'),dict):raise ValueError('指标缺失')
        for group in ('services','sites'):
            rows=data.get(group,[])
            if not isinstance(rows,list) or len(rows)>180:raise ValueError('清单过长')
            for r in rows:
                if not isinstance(r.get('name'),str) or not r['name'] or len(r['name'])>120:
                    raise ValueError('名称无效')
        allowed=data.get('allowed_services',[])
        if not isinstance(allowed,list) or any(not SERVICE.fullmatch(s) for s in allowed):
            raise ValueError('恢复项目无效')
        body=redact(data)
        body.pop('receipts',None)
        now=self.now()
        previous,prev=self.latest(host)
        if previous and previous>=now:raise ValueError('采样过于频繁')
        self.db.execute('INSERT INTO samples VALUES (?,?,?)',(host,now,enc(body)))
        hour=now//3600*3600
        self.db.execute('INSERT OR REPLACE INTO hours VALUES (?,?,?)',(host,hour,enc(self.aggregate(host,hour,now+1))))
        self.put('seq:'+host,ts)
        self.resolve('offline:'+host,'已重新收到节点上报')
        for receipt in data.get('receipts',[]):
            r=self.db.execute("SELECT * FROM events WHERE id=? AND status='已派发' AND active=1",(receipt['id'],)).fetchone()
            if r and json.loads(r['action']).get('host')==host:
                self.db.execute("UPDATE events SET status=?,detail=?,notify=1,t=? WHERE id=?",
                    ('待核实' if receipt.get('status')=='success' else '恢复未确认','已收到节点回执，等待下一次业务检测',now,r['id']))
        commands=[]
        before={r['name']:r for r in prev.get('services',[])}
        for row in body.get('services',[]):
            old=before.get(row['name'])
            if not old or old.get('kind')!=row.get('kind'):continue
            changes=[]
            if row.get('version') and old.get('version') and row['version']!=old['version']:
                changes.append(f"版本 {old['version']} → {row['version']}")
            if row.get('restarts',0)>old.get('restarts',0):
                changes.append(f"重启次数 {old.get('restarts',0)} → {row['restarts']}")
            if changes:
                self.event('change',NAMES.get(host,host)+' · '+row['name'],'，'.join(changes),'变更记录')
        if host=='beijing':
            stale=body.get('inventory_status')=='stale' or bool(body.get('gaps'))
            self.observe('inventory:'+host,'北京服务器 · 本机采集','down' if stale else 'up',note='服务指标采集不完整，等待本机恢复。')
        for name,info in body.get('backups',{}).items():
            self.observe('backup:'+host+':'+name,NAMES.get(host,host)+' · '+name+' 备份',
                         'up' if info.get('ok') else 'down',note='备份文件缺失、为空或超过预期时间，请检查。')
        from .service_expectations import stored,observe_rule
        rules=stored(self)
        for group in ('services','sites'):
            for row in body.get(group,[]):
                label=row['name']
                key=('service.' if group=='services' else 'site.')+host+'.'+label
                title=NAMES.get(host,host)+' · '+label
                action={'host':host,'service':label} if group=='services' and label in allowed else None
                rule=rules.get(key)
                if rule and rule['kind']==row.get('kind'):
                    result=observe_rule(self,rule,now,body,action)
                    if result:commands.append(result)
                    continue
                observed=row.get('status')
                if group=='services' and row.get('kind')=='docker' and row.get('state')=='exited':
                    if before.get(label,{}).get('status')=='up':self.put('stopped:'+key,True)
                    if self.get('stopped:'+key):observed='down'
                elif observed=='up' and self.get('stopped:'+key):
                    self.put('stopped:'+key,False)
                result=self.observe(key,title,observed,action)
                if result:commands.append(result)
                days=row.get('days_left')
                if group=='sites' and type(days) in (int,float):
                    self.observe('tls:'+key,title+' 证书','down' if days<=14 else 'up',note=f'证书剩余 {days} 天')
        for k,name,limit in [('cpu','CPU',95),('ram','内存',94),('disk','磁盘',90)]:
            n=body['metrics'].get(k)
            if type(n) in (int,float):
                self.observe(k+':'+host,NAMES.get(host,host)+' · '+name,'down' if n>=limit else 'up',note=f'使用率 {n:.1f}%')
        response=dict(ok=True,server_time=now,commands=commands,important_only=self.get('notify_level','important')=='important')
        if host=='la':
            from .repairs import heartbeat
            heartbeat(self,data,response)
            response['openai_down']=bool(self.get('openai_outage',False))
            at,bj=self.latest('beijing')
            if at and now-at<210:
                response['beijing_disk_high']=(bj['metrics'].get('disk') or 0)>=85
        return response

    def observe(self,key,title,status,action=None,note=''):
        now=self.now()
        last,count=self.get('counter:'+key,[0,0])
        if now-last<40:return
        count=(count+1 if now-last<190 else 1) if status=='down' else 0
        self.put('counter:'+key,[now,count])
        if status=='up':
            self.resolve(key,'已重新通过检查')
            return
        if count<3:return
        r=self.current(key)
        if not r:
            auto=action and self.get('mode','managed')=='managed' and self.get('allow:'+key) and not self.cfg['paused']
            detail=note or '连续三次检测异常，请检查服务及依赖'
            if action:detail+='。可尝试一次重启，可能短暂中断。'
            if auto:self.event('auto_decision','MyAgent · 自动批准',title+' · 按已授权策略尝试恢复','已批准')
            self.event(key,title,detail,'待派发' if auto else '持续异常',active=True,
                       approval=bool(action and not auto and not self.cfg['paused']),notify=not auto,action=action)
            r=self.current(key)
        if not action or self.cfg['paused'] or self.get('mode','managed')=='observe' or r['status']!='待派发':return
        if now-r['t']>120 or self.get('last:'+key,0)>now-1800 or json.loads(r['action'])!=action:return
        self.put('last:'+key,now)
        self.db.execute("UPDATE events SET status='已派发',t=? WHERE id=?",(now,r['id']))
        return dict(id=r['id'],action='restart',service=action['service'],expires=now+120)

    def tasks(self,items):
        from .agent_four import date_of
        from .investigation import buddy
        items=[dict(x) for x in items]
        for x in items:
            if not buddy(x):continue
            day=date_of(x.get('timestamp'),self)
            if not day or day!=self.day():continue
            k='signed:'+x['id']
            if x['status']=='success' and x.get('reason')=='log_evidence':
                self.put(k,dict(day=day,run=x['run_id']))
            elif (self.get(k) or {}).get('day')==day and x['status']=='unknown':
                x.update(today_signed=True,detail='当天已核实签到，最新运行仍待核验，不重跑。',retryable=False,available=False)
        self.put('tasks',items)
        todo=[]
        for item in items:
            key=item['id']
            if item['status']=='success':
                self.resolve(key,item['detail'])
                continue
            if item['status']=='running':continue
            label={'auth':'等待授权','unknown':'待核实','failed':'任务失败','warning':'部分异常'}.get(item['status'],'待核实')
            old=self.current(key)
            url=item.get('url') or ''
            values=[key,str(item.get('run_id')),item.get('attempt')]
            identity=enc(values)
            if not old or old['status']!=label or old['action']!=identity or old['detail']!=item['detail']:
                self.event(key,item['name'],item['detail'],label,active=True,notify=True,action=values,
                           url=url if url.startswith('https://') else '')
                self.put('first:'+key,self.now())
            if (self.get('mode','managed')!='managed' or self.cfg['paused'] or not item['available'] or not self.get('allow:'+key) or not item['retryable']
                or item['status']!='failed' or item.get('retries',0)>=2):continue
            delay=600 if item.get('retries',0) else 120
            if self.now()-self.get('first:'+key,self.now())<delay:continue
            if self.db.execute('INSERT OR IGNORE INTO sent VALUES (?,?)',(identity,self.now())).rowcount:
                todo.append(item)
        return todo

    def maintenance_flag(self):
        if not (self.path/'maintenance.installed').is_file():return
        flag=self.path/'maintenance.enabled'
        if self.get('mode','managed')=='managed' and not self.cfg['paused'] and self.get('allow:cleanup.beijing') and not (self.path/'PAUSE').exists():
            flag.touch(mode=0o600)
        else:flag.unlink(missing_ok=True)

    def maintenance(self):
        self.maintenance_flag()
        report=Path('/maintenance/status.json')
        if report.is_file():
            result=json.loads(report.read_bytes())
            if result['ts']!=self.get('cleanup_ts'):
                note=f"使用率 {result['before']}% → {result['after']}%，可用空间增加 {result['freed']/1048576:.0f} MB。"
                for key,label in [('logs','系统日志'),('desk','MyDesk'),('sites','网站目录')]:
                    if key in result['sizes']:note+=f" {label} {result['sizes'][key]/1048576:.0f} MB。"
                if result['failed']:note+=' 待检查项目 '+', '.join(result['failed'])
                self.event('cleanup','北京服务器 · 磁盘维护',note,'需检查' if result['failed'] else '已完成',
                           notify=bool(result['failed']) or result['after']>=75)
                self.put('cleanup_ts',result['ts'])
        now=self.now()
        for host in self.tokens:
            t,_=self.latest(host)
            key='offline:'+host
            if t and now-t>=210 and not self.current(key):
                self.event(key,NAMES.get(host,host)+'上报中断','已超过三分钟未收到新数据，需结合异地检查核实','待核实',active=True,notify=True)
        from .autopilot import settle
        for r in self.db.execute("SELECT * FROM events WHERE approval=1 AND t<?",(now-900,)).fetchall():settle(self,r,'审批已过期')
        self.db.execute("UPDATE events SET approval=0,notify=0,status='审批已过期' WHERE approval=1 AND t<?",(now-900,))
        self.db.execute("UPDATE events SET status='待核实' WHERE status IN ('已派发','待派发') AND t<?",(now-300,))
        if now-self.get('pruned',0)>3600:
            self.db.execute('DELETE FROM samples WHERE t<?',(now-7*86400,))
            self.db.execute('DELETE FROM hours WHERE t<?',(now-90*86400,))
            self.db.execute('DELETE FROM events WHERE active=0 AND t<?',(now-90*86400,))
            self.db.execute('DELETE FROM sent WHERE t<?',(now-90*86400,))
            self.put('pruned',now)
