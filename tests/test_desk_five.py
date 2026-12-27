import asyncio
import json
import tempfile
import unittest
from datetime import datetime, timezone, timedelta
from pathlib import Path
from unittest.mock import patch, AsyncMock, Mock
from uuid import uuid4

from mydesk.domain import Desk
from mydesk.steward import Watch
from mydesk.steward_chat import Operator
from mydesk.codex_transport import run_native
from mydesk.dsh_engine import Engine, Job, public_view


class PublicWire:
    """Only public messages and operation metadata may reach the phone."""
    def __init__(self):
        self.queue=[]
        self.started=False

    async def send_json(self,msg):
        method=msg.get('method')
        if method=='initialize':
            self.queue.append(dict(id=msg['id'],result={}))
        if method=='thread/start':
            self.queue.append(dict(id=msg['id'],result={'thread':{'id':'abc'}}))
        if method=='turn/start':
            self.queue.append(dict(id=msg['id'],result={'turn':{'id':'turn'}}))
            def event(op,**data):
                row=dict(method='item/'+op,params=dict(threadId='abc',turnId='turn',**data))
                if op=='tool/call':row['id']=len(self.queue)+22
                self.queue.append(row)
            event('agentMessage/delta',itemId='m1',delta='我先')
            event('agentMessage/delta',itemId='m1',delta='查看记录。')
            event('completed',item=dict(type='agentMessage',id='m1',phase='commentary',text='我先查看记录。'))
            event('completed',item=dict(type='reasoning',id='private',text='internal-hidden'))
            event('tool/call',tool='desk_delta_board',callId='c1',arguments={'private':'arguments-hidden'})
            event('completed',item=dict(type='agentMessage',id='m2',phase='commentary',text='我再核对时间。'))
            event('tool/call',tool='desk_delta_board',callId='c2',arguments={})
            event('started',item=dict(type='commandExecution',id='r1',command='command-hidden'))
            event('completed',item=dict(type='commandExecution',id='r1',exitCode=1,aggregatedOutput='output-hidden'))
            event('agentMessage/delta',itemId='m3',delta='已核对。')
            event('completed',item=dict(type='agentMessage',id='m3',phase='final_answer',text='已核对。'))
            self.queue.append(dict(method='turn/completed',params={'threadId':'abc','turn':{'id':'turn','status':'completed'}}))

    async def receive_json(self,timeout):
        if not self.started:
            self.started=True
            return {'cwd':'/sessions/test'}
        return self.queue.pop(0)


class ProgressTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        root=tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        directory=Path(root.name)
        self.w=Watch(directory,{})
        self.addCleanup(self.w.db.close)
        rt=AsyncMock()
        rt.config={'timezone':'Asia/Shanghai'}
        rt.snapshot.return_value={'reminders':[],'tasks':[],'inbox':{},'feeds':{},'attention':[]}
        self.agent=Operator(rt,directory,self.w)
        self.store=self.agent.store
        self.store.save('local',dict(model='gpt-6.2-sol',proxy='',api_key='sample-not-real',base_url='https://api.openai.com/v1'))
        self.engine=Engine(self.agent,'local',directory)
        self.addAsyncCleanup(self.engine.close)
        self.request=dict(text='帮我查看一下工作台',provider='openai',request_id=uuid4().hex)

    async def test_real_transport_tool_boundaries_and_history(self):
        snapshots=[]
        async def perform(path,task,cfg,provider,tools,budget,progress,*args,**kw):
            async def tool(name,arguments):
                snapshots.append(json.loads(json.dumps(self.engine.status(self.request['request_id']))))
                return {'response':'payload-hidden'}
            tools.invoke=tool
            return await run_native(PublicWire(),task,cfg,tools,progress,None,None,[])
        with patch('mydesk.dsh_engine.run_harness',side_effect=perform) as harness:
            start=self.engine.admit(self.request)
            await self.engine.active[start['request_id']].task
            self.assertEqual(harness.await_count,1)
        done=self.engine.status(start['request_id'])
        self.assertEqual(done['reply'],'已核对。')
        self.assertEqual(len(snapshots),2)
        self.assertIn('我先查看记录。',str(snapshots[0]['timeline']))
        self.assertIn('我先查看记录。',str(snapshots[1]['timeline']))
        self.assertIn('我再核对时间。',str(snapshots[1]['timeline']))
        history=self.store.history('local',start['session_id'])['messages'][-1]
        for row in (done,history):
            entries=row['timeline']
            self.assertNotIn('-hidden',str(entries))
            self.assertEqual([e['text'] for e in entries if e['kind']=='note'],['我先查看记录。','我再核对时间。'])
            self.assertEqual(len({e['seq'] for e in entries}),len(entries))
            self.assertNotIn('已核对。',str(entries))
            self.assertTrue(any(e['status']=='failed' for e in entries))
            self.assertTrue(all(e['status']!='running' for e in entries))
        self.assertEqual(done['timeline'],history['timeline'])
        self.assertEqual(self.engine.admit(self.request)['timeline'],done['timeline'])

    async def test_approval_is_not_a_public_note(self):
        job=Job(self.request)
        job.update('Codex 正在回复','继续核对')
        job.update('正在检查服务','')
        job.data.update(state='approval',reply='审批正文不应出现在进度里',approval_id='proof')
        job.update('正在核对确认结果','')
        self.assertIn('继续核对',str(public_view(job.data)['timeline']))
        self.assertNotIn('审批正文',str(job.data['timeline']))

    async def test_stop_and_failure_keep_prior_visible_text(self):
        async def block(*args,**kwargs):
            p=args[6]
            p('正在回复','已经查到记录。')
            p('核对下一项','')
            ready.set()
            if stopped:await asyncio.Event().wait()
            raise ValueError('读取失败')
        for stopped in (True,False):
            ready=asyncio.Event()
            rid=uuid4().hex
            with patch('mydesk.dsh_engine.run_harness',side_effect=block):
                start=self.engine.admit(dict(self.request,request_id=rid))
                task=self.engine.active[rid].task
                await asyncio.wait_for(ready.wait(),5)
                if stopped:await self.engine.request('interrupt',{'request_id':rid})
                await task
            self.assertEqual(self.engine.status(rid)['state'],'cancelled' if stopped else 'failed')
            h=self.store.history('local',start['session_id'])['messages'][-1]
            self.assertIn('已经查到记录。',str(h['timeline']))

    async def test_session_model_cannot_change_defaults(self):
        async def echo(p,t,cfg,*other,**kw):
            return cfg['model']+' '+cfg['effort']
        with patch('mydesk.dsh_engine.run_harness',side_effect=echo):
            model='gpt-6.1-terra'
            a=self.engine.admit(dict(self.request,conversation_model=model,conversation_effort='low'))
            await self.engine.active[a['request_id']].task
            self.assertEqual(self.engine.status(a['request_id'])['reply'],model+' low')
            b=self.engine.admit(dict(self.request,session_id=a['session_id'],request_id=uuid4().hex))
            await self.engine.active[b['request_id']].task
            self.assertEqual(self.engine.status(b['request_id'])['reply'],model+' low')
            self.assertEqual(self.engine.config('openai')['model'],'gpt-6.2-sol')
            bad=dict(self.request,conversation_model='other',request_id=uuid4().hex,conversation_effort='low')
            with self.assertRaises(ValueError):self.engine.admit(bad)
            info=await self.engine.settings({'op':'status'})
            self.assertEqual(info['model'],'gpt-6.2-sol')
            self.assertIn('conversation_models',info)

    async def test_screen_context_is_limited_and_ephemeral(self):
        with patch('mydesk.dsh_engine.run_harness',return_value='已检查') as harness:
            start=self.engine.admit(dict(self.request,screen={'page':'server','host':'北京服务器','cpu':12.6,'command':'private-untrusted'}))
            await self.engine.active[start['request_id']].task
            prompt=harness.call_args.args[1]['prompt']
            self.assertIn('北京服务器',prompt)
            self.assertNotIn('private-untrusted',prompt)
            self.assertNotIn('screen',self.engine.status(start['request_id']))


    def test_review_notification_is_actionable_and_retires(self):
        from mydesk.autopilot import finish
        self.w.event('decision:'+self.request['request_id'],'批准','等待回复','待确认',notify=True)
        self.w.event('github.example','工具','需要检查','待核实',active=True)
        self.assertEqual(len(self.w.workbench()),1)
        self.assertEqual(self.w.workbench()[0]['route'],'chat')
        finish(self.w,self.request['request_id'],'已批准')
        self.assertEqual(self.w.workbench(),[])
        self.assertEqual(self.w.db.execute('SELECT count(*) FROM archive_queue').fetchone()[0],1)

    def test_live_inventory_uses_expected_states_and_hides_private_fields(self):
        self.w.tokens={'beijing':'example'}
        sample=dict(services=[dict(name='reader',kind='docker',status='up',expected='stopped',
                                  actual='已停止',state='exited',secret='never-release')],
                    sites=[dict(name='site',status='up',url='private',days_left=30)])
        with patch.object(self.w,'evaluated',return_value=(self.w.now(),sample)):
            entry=self.w.manage({'op':'monitor'})['hosts'][0]
            self.assertTrue(entry['fresh'])
            self.assertEqual(entry['services'][0]['status'],'up')
            self.assertNotIn('never-release',str(entry))
            self.assertNotIn('private',str(entry))
        with patch.object(self.w,'evaluated',return_value=(self.w.now()-500,sample)):
            entry=self.w.manage({'op':'monitor'})['hosts'][0]
            self.assertFalse(entry['fresh'])
            self.assertEqual(entry['services'][0]['status'],'unknown')

    def test_in_progress_and_completed_use_one_run_identity(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        d=Desk(Path(tmp.name)/'runs.db')
        now=datetime(2026,1,1,tzinfo=timezone.utc)
        for attempt,status,state in [(1,'running','in_progress'),(1,'failed','completed'),(2,'success','completed')]:
            d.report_task(dict(task_id='github.a',task_name='a',source='GitHub Actions',
                event_id=f'github.a.cafecafecafecafe.88.{attempt}.{state}',timestamp=now.isoformat(),message='test',status=status),now)
        self.assertEqual(d.snapshot(now)['tasks'][0]['run_count'],2)
        self.assertEqual([r['status'] for r in d.task_page('github.a')['items']],['success','failed'])


class TaskPages(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.d=Desk(Path(tmp.name)/'desk.db')
        self.now=datetime(2026,1,1,tzinfo=timezone.utc)
        for i in range(47):self.put('a' if i<45 else 'b',i)

    def put(self,k,i):
        self.d.report_task(dict(task_id=k,task_name='同名任务',status='success' if i%2==0 else 'failed',
            message=str(i),timestamp=self.now.isoformat(),source='fixture',event_id=str(i)),self.now)

    def test_stable_history_window_with_retained_counts(self):
        a=self.d.task_page('a',1,'all',None)
        self.assertEqual((a['total'],a['pages'],len(a['items'])),(45,3,20))
        self.put('a',47)
        b=self.d.task_page('a',2,'all',a['anchor'])
        self.assertEqual(b['total'],45)
        self.assertEqual([x['message'] for x in a['items']+b['items']],[str(i) for i in range(44,4,-1)])
        self.assertEqual(self.d.task_page('b',1,'all',None)['total'],2)
        self.assertEqual(self.d.task_page('a',1,'failed',None)['total'],23)
        self.assertEqual(self.d.task_page('a',1,'success',None)['total'],23)
        for invalid in (('bad;id',1,'all',None),('a',0,'all',None),('a',True,'all',None),('a',1,'raw',None),('a',1,'all',-1)):
            with self.assertRaises(ValueError):self.d.task_page(*invalid)

    def test_task_snapshot_counts_per_identity(self):
        entries=self.d.snapshot(self.now)['tasks']
        self.assertEqual({e['task_id']:e['run_count'] for e in entries},{'a':45,'b':2})
