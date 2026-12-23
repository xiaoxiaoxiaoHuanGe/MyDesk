"""Review GitHub task receipts. The steward owns scheduling and user consent.

Only explicit, independently provisioned bindings can use the write path.
Claims precede the HTTP request. A timeout or a crash leaves a claim until
another attempt is actually observed, never an invitation to replay the POST.
"""
import asyncio
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
from urllib.parse import quote, urlencode
from zoneinfo import ZoneInfo

from .domain import instant, stamp
from .github_checkins import CheckinGitHub, bound_run, log_lines, receipt_for, task_binding
from .task_result import REASONS, parse_result


def _tokens():
    try:
        raw = os.environ.get('MYAGENT_GITHUB_RETRY_TOKENS')
        if raw is None:
            raw = Path('/data/myagent-retry-tokens.json').read_text(encoding='utf-8')
        values = json.loads(raw)
        if isinstance(values, dict):
            return {key:value for key,value in values.items()
                    if isinstance(value,str) and re.fullmatch(r'[!-~]{1,4096}',value)}
    except (ValueError,OSError,RecursionError):
        pass
    return {}


def _today(rt):
    return datetime.now(ZoneInfo(rt.config.get('timezone','Asia/Shanghai'))).date().isoformat()


def _history(db, binding, account, day):
    if not db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='github_retries'").fetchone():
        return []
    return db.execute('SELECT * FROM github_retries WHERE binding=? AND account=? AND day=? ORDER BY rowid',
                      (binding,account,day)).fetchall()


def _count(receipt, attempt, history):
    # A rerun is itself one retry. Also count retries performed inside the scripts.
    return max(0,attempt-1,len(history)) + receipt.get('retries',0) + sum(
        row['internal'] for row in history if row['attempt']<attempt)


def _review(rt):
    """No network, scheduler advances, raw log messages or model calls."""
    now = datetime.now(timezone.utc)
    tokens = _tokens()
    items = []
    with rt.desk.connect() as db:
        feed = db.execute("SELECT data,updated_at FROM feeds WHERE name='github_tasks'").fetchone()
        fresh = feed and 0 <= (now-instant(feed['updated_at'])).total_seconds() <= 1200
        reports = {v['task_id']:v for v in json.loads(feed['data'])['items']} if feed else {}
        for key,spec in rt.config.get('github_tasks',{}).items():
            if not spec.get('enabled',True):
                continue
            task = 'github.' + key
            binding = task_binding(spec)
            ident = task + '.' + binding
            report = reports.get(task,{})
            event = db.execute('SELECT event_id,timestamp,status FROM task_events WHERE task_id=? '
                               'ORDER BY timestamp DESC,id DESC LIMIT 1',(task,)).fetchone()
            match = event and re.fullmatch(re.escape(ident)+r'\.(\d+)\.(\d+)\.[a-z_]+',event['event_id'])
            item = dict(id=ident,name=spec['name'],detail='尚未收到当前工作流的运行记录',status='unknown',
                        available=False,retryable=False,run_id='',attempt=0,retries=0,reason='missing',
                        timestamp=None,account='',business_date='')
            items.append(item)
            if not fresh or report.get('error') or report.get('binding')!=binding:
                item.update(reason='monitor',detail='GitHub 监控读取失败或数据过期，等待重新核实')
                continue
            if not match:
                continue
            run_id, attempt = match[1], int(match[2])
            item.update(run_id=run_id,attempt=attempt,timestamp=event['timestamp'])
            if (now-instant(event['timestamp'])).total_seconds() > spec.get('max_age_hours',36)*3600:
                item.update(reason='overdue',detail='超过预期时间未收到新的运行记录，请核查调度')
                continue
            receipt = report.get('receipt',{})
            if receipt.get('event_id')!=event['event_id']:
                receipt = {}
            status = event['status']
            reason = receipt.get('reason','unknown')
            day, account = receipt.get('date',''), receipt.get('account','')
            history = _history(db,binding,account,day)
            retries = _count(receipt,attempt,history)
            available = bool(spec['adapter']=='standard' and receipt.get('isolated') and receipt.get('idempotent')
                             and tokens.get(ident) and tokens[ident]!=spec.get('token'))
            details = {'success':'业务已完成', 'warning':'部分账号未完成，无法单独重试',
                       'failed':'业务失败', 'unknown':'业务结果待核实', 'running':'工作流执行中'}
            detail = details[status]
            if spec['adapter']=='workflow' and status!='running':
                detail = ('工作流执行成功' if status=='success' else '工作流未成功') + '，未接入业务回执'
                if status=='success':
                    status='unknown'
            if reason=='auth' and status!='success':
                status='auth'
            if reason!='unknown' and reason in REASONS:
                detail += '，' + REASONS[reason]
            if status=='failed' and [day,account] in report.get('completed',[]):
                status,detail = 'success','同一账号当日已签到，后续运行异常，无需补签'
            pending = history and (history[-1]['run_id']!=run_id or history[-1]['attempt']>=attempt)
            retryable = bool(available and receipt.get('safe') and status=='failed' and day==_today(rt)
                             and not pending and retries<2 and not report.get('pending')
                             and report['cursor']==int(run_id))
            if pending and status=='failed':
                status,detail = 'unknown','已发出重试请求，等待新的业务回执'
                if history[-1]['state']=='denied':
                    status,detail = 'auth','工作流重试授权不可用，请核对任务操作权限'
            elif status=='failed' and retries>=2:
                detail += '，已达到重试上限'
            elif status=='failed' and not receipt.get('safe'):
                detail += '，没有安全重试依据'
            item.update(status=status,detail=detail,available=available,retryable=retryable,retries=retries,
                        reason=reason,business_date=day,account=account)
    return items


async def inspect_tasks(rt):
    return await asyncio.to_thread(_review,rt)


_CATEGORIES = (
    (r'(?i)\b(?:session expired|token (?:expired|invalid)|unauthenticated|unauthorized|login required)\b|登录(?:已)?失效|请重新登录|会话过期', '登录或授权异常，请到原站核实'),
    (r'(?i)\b429\b|too many requests|请求过于频繁', '请求频率受限'),
    (r'(?i)timeout|timed out|econn(?:reset|refused)|connection (?:failed|reset)|name resolution|超时|网络异常', '网络或超时错误，请检查任务到目标站点的连接'),
    (r'(?i)module not found|ModuleNotFoundError|ImportError', '运行环境依赖异常'),
    (r'(?i)通知失败|failed to send|webhook error', '通知异常，请单独核实业务是否完成'),
)


async def diagnostics(rt):
    """Use private read-only step metadata, never treat free-form text as a receipt."""
    items=await inspect_tasks(rt)
    if not hasattr(rt,'diagnosis_cache'):
        rt.diagnosis_cache={}
    specs={'github.'+key+'.'+task_binding(spec):spec for key,spec in rt.config.get('github_tasks',{}).items()}
    loop=asyncio.get_running_loop()
    slots=asyncio.Semaphore(3)

    async def enrich(item):
        spec=specs.get(item['id'])
        if not spec or item['status']!='failed' or item['reason']!='unknown' or not item.get('run_id'):
            return
        key=(item['id'],item['run_id'],item['attempt'])
        until,hint=rt.diagnosis_cache.get(key,(0,''))
        if loop.time()>=until:
            hint=''
            client=CheckinGitHub(rt.session,spec)
            try:
                async with slots,asyncio.timeout(9):
                    path=f"/actions/runs/{int(item['run_id'])}/attempts/{int(item['attempt'])}/jobs?per_page=100"
                    jobs=(await client.request('GET',path))['jobs']
                    job=next(r for r in jobs if r['conclusion']=='failure')
                    step=next((s for s in job.get('steps',[]) if s.get('conclusion')=='failure'),{})
                    if type(step.get('number')) is int:
                        hint=f"第 {step['number']} 步失败"
                    log='\n'.join(log_lines(await client.job_log(int(job['id']))))
                    found=[label for regex,label in _CATEGORIES if re.search(regex,log)]
                    if found:hint+='。日志线索为'+'、'.join(found[:2])
            except Exception:
                # A missing job log must not interfere with other task or inbox delivery.
                pass
            if len(rt.diagnosis_cache)>256:rt.diagnosis_cache.clear()
            rt.diagnosis_cache[key]=(loop.time()+(21600 if hint else 900),hint)
        if hint:item['detail']+='。'+hint
    pending=[asyncio.create_task(enrich(item)) for item in items]
    if pending:
        _,unfinished=await asyncio.wait(pending,timeout=10)
        for t in unfinished:t.cancel()
        await asyncio.gather(*pending,return_exceptions=True)
    return items


async def _verify(github,spec,item):
    """Check the current branch head, attempt, job boundary and receipt again."""
    query = urlencode({'branch':spec['ref'],'per_page':1})
    data = await github.request('GET',f"/actions/workflows/{quote(spec['workflow'],safe='')}/runs?{query}")
    run = data['workflow_runs'][0]
    run_id, attempt = item['run_id'],item['attempt']
    if (not bound_run(spec,run) or str(run['id'])!=run_id or run.get('run_attempt')!=attempt
            or run.get('status')!='completed' or instant(run['updated_at'])!=instant(item['timestamp'])):
        return None
    jobs = await github.request('GET',f'/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100')
    if len(jobs['jobs'])!=1:
        return None
    job = jobs['jobs'][0]
    if sum(s.get('name')==spec['step'] for s in job['steps'])!=1:
        return None
    lines = log_lines(await github.job_log(job['id']))
    evidence = receipt_for(run,jobs,job,parse_result(lines),lines)
    if (evidence.get('safe') and evidence['date']==item['business_date'] and
            evidence['account']==item['account'] and evidence['reason']==item['reason']):
        return evidence
    return None


def _claim(rt,item,evidence,spec):
    binding = task_binding(spec)
    account,day = evidence['account'],evidence['date']
    run_id,attempt = item['run_id'],item['attempt']
    with rt.desk.connect() as db:
        db.execute('BEGIN IMMEDIATE')
        db.execute('''CREATE TABLE IF NOT EXISTS github_retries(
            binding TEXT, account TEXT, day TEXT, run_id TEXT, attempt INTEGER, internal INTEGER,
            created_at TEXT, state TEXT, PRIMARY KEY(binding,account,day,run_id,attempt))''')
        history = _history(db,binding,account,day)
        if (day!=_today(rt) or _count(evidence,attempt,history)>=2 or
                any(row['run_id']!=run_id or row['attempt']>=attempt for row in history)):
            return False
        db.execute('INSERT INTO github_retries VALUES (?,?,?,?,?,?,?,?)',
                   (binding,account,day,run_id,attempt,evidence['retries'],stamp(datetime.now(timezone.utc)),'pending'))
        return True


def _denied(rt,spec,item):
    with rt.desk.connect() as db:
        db.execute("UPDATE github_retries SET state='denied' WHERE binding=? AND run_id=? AND attempt=?",
                   (task_binding(spec),item['run_id'],item['attempt']))


async def retry_task(rt,task_id,run_id,attempt):
    refused = dict(status='failed',message='任务、授权或业务回执已变化，本次未重试')
    if type(attempt) is not int or not isinstance(run_id,str):
        return refused
    item = next((i for i in await inspect_tasks(rt) if i['id']==task_id and i['run_id']==run_id
                 and i['attempt']==attempt and i['retryable']),None)
    if not item:
        return refused
    key = task_id.split('.')[1]
    spec = dict(rt.config['github_tasks'][key])
    github = CheckinGitHub(rt.session,spec)
    try:
        evidence = await _verify(github,spec,item)
    except Exception:
        return dict(status='unknown',message='未核实最新运行和业务结果，本次未重试')
    if not evidence or item not in await inspect_tasks(rt):
        return refused
    token = (await asyncio.to_thread(_tokens)).get(task_id)
    if not token or token==spec.get('token') or rt.config['github_tasks'].get(key)!=spec:
        return refused
    if not await asyncio.to_thread(_claim,rt,item,evidence,spec):
        return refused
    try:
        await github.rerun_failed(run_id,token)
    except PermissionError:
        await asyncio.to_thread(_denied,rt,spec,item)
        return dict(status='failed',message='没有重试权限，请核对授权')
    except Exception:
        return dict(status='unknown',message='重试回执待核实，不重复发送')
    return dict(status='queued',message='已请求重试，等待业务结果')
