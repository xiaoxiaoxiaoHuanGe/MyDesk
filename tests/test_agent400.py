import asyncio,tempfile,unittest
from pathlib import Path
from datetime import datetime,timedelta,timezone
from unittest.mock import AsyncMock
from mydesk import investigation as inv
from mydesk.steward import Watch
from mydesk.domain import Desk

class V4(unittest.IsolatedAsyncioTestCase):
 def setUp(self):
    t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup)
    self.p=Path(t.name)
    self.w=Watch(self.p,{})
    self.addCleanup(self.w.db.close)
    self.item=dict(id='github.demo.binding',name='WorkBuddy每日签到',reason='unknown',status='unknown',attempt=1,available=False,retryable=False,detail='工作流执行成功，无回执')
    self.fresh='[09:00:00][账号1] ✅签到成功 +100积分（签到连签7天）'
    self.already='[账号1] ✅签到: 今天已签到（签到连签7天）'
    self.cleanup='[账号1] ⚠️ App 会话清理未成功（不影响任务到账）'
    self.warn=['[账号1] ✗ bootstrap 失败：HTTP 500','[账号1] ⚠️ 解锁 App 强大能力: 触发失败，下轮重试']
 def data(self,rid,lines):
    return dict(run_id=rid,attempt=1,conclusion='success',adapter='workflow',complete=True,lines=lines)
 async def test_replay(self):
    w=self.w
    for rid,lines in [('10101',[self.fresh]),('10102',[self.already]),('10103',[self.already]+self.warn)]:
        row=dict(self.item,run_id=rid)
        data=self.data(rid,lines+[self.cleanup])
        desk=AsyncMock();desk.call.return_value=data
        result=await inv.reconcile(w,desk,[row])
        self.assertEqual(result[0]['status'],'success',rid)
        w.tasks(result)
        self.assertEqual(w.db.execute('SELECT count(*) FROM events WHERE notify=1').fetchone()[0],0)
    self.assertIn('附加',result[0]['detail'])
 async def test_conflicts(self):
    for lines in [[self.already,'签到失败'],[self.already,'[账号2] 未签到'],['未签到成功'],['今天已签到？'],['[账号1] 模拟✅签到成功']]:
        self.assertFalse(inv.checkin_result(self.data('1',lines)))
    self.assertFalse(inv.checkin_result(dict(self.data('1',[self.already]),complete=False)))
    self.assertFalse(inv.checkin_result(dict(self.data('1',[self.already]),conclusion='failure')))
 def test_notification_gate(self):
    w=self.w
    w.tasks([dict(self.item,run_id='1')])
    self.assertEqual(w.current(self.item['id'])['notify'],0)
    w.tasks([dict(self.item,run_id='2',status='failed',detail='明确失败')])
    self.assertEqual(w.current(self.item['id'])['notify'],1)
 def test_nag_persistence(self):
    now=datetime.now(timezone.utc);p=self.p/'desk.sqlite3'
    desk=Desk(p);row=desk.create_reminder('test',now+timedelta(minutes=2),now,nag_minutes=5)
    self.assertEqual(Desk(p).snapshot(now)['reminders'][0]['nag_minutes'],5)
    stopped=desk.reminder_action(row['id'],'stop_nag',now,revision=row['revision'])
    self.assertEqual(stopped['nag_minutes'],0)
    self.assertEqual(stopped['status'],'pending')
    desk.reminder_action(row['id'],'complete',now,revision=row['revision'])
    self.assertFalse(desk.snapshot(now+timedelta(minutes=15))['reminders'])

 async def test_automation(self):
    from mydesk import agent_four as mod
    w=self.w;w.put('mode','managed')
    rule=mod.automation(w,dict(kind='disk',threshold=80,samples=2))
    key=mod.add(w,rule);self.assertEqual(mod.add(w,rule),key)
    clock=[1000];w.clock=lambda:clock[0]
    w.latest=lambda _: (clock[0],dict(metrics={'disk':92}))
    await mod.tick(w,None);await mod.tick(w,None)
    self.assertFalse(w.current('automation:'+key))
    clock[0]+=60;await mod.tick(w,None)
    self.assertTrue(w.current('automation:'+key)['notify'])
    clock[0]+=60;await mod.tick(w,None)
    self.assertEqual(len(w.events()),1)
    mod.apply_setting(w,dict(op='automation',id=key,enabled=False))
    self.assertFalse(w.current('automation:'+key))

 async def test_preferences_persist(self):
    from mydesk import agent_four as mod
    w=self.w
    mod.apply_setting(w,dict(op='alerts',level='important'))
    w.manage(dict(op='remember',text='喜欢短回答'))
    reread=Watch(self.p,{})
    self.addCleanup(reread.db.close)
    self.assertEqual(mod.profile(reread)['memory'][0]['body'],'喜欢短回答')
    for subject,status in [('advice','建议'),('github.demo','待核实'),('cleanup','已完成'),('job:demo','已完成')]:
        self.assertFalse(mod.permit(reread,subject,status))
    for subject,status in [('decision:1','待确认'),('offline:la','待核实'),('github.demo','任务失败'),('github.demo','等待授权')]:
        self.assertTrue(mod.permit(reread,subject,status))

 async def test_image_roundtrip_and_cost(self):
    from mydesk import agent_media as media
    from mydesk.assistant_store import AssistantStore
    from mydesk.billing import Ledger
    from types import SimpleNamespace
    from unittest.mock import patch
    import base64
    w=self.w;ledger=Ledger(w)
    e=SimpleNamespace(store=AssistantStore(self.p),user='a',watch=w)
    with e.store.connect() as db:
        media.initialize(db)
        db.execute('insert into conversations values(?,?,?,?,?)',('a','s','test','now','{}'))
    opt=dict(n=1,model='gpt-image-2.6-flare',prompt='abstract')
    test=b'\x89PNG\r\n\x1a\n' + b'fixture'
    response=dict(data=[dict(b64_json=base64.b64encode(test))],usage=dict(input_tokens=10,output_tokens=15,input_tokens_details=dict(text_tokens=10)))
    with patch('mydesk.agent_media.api',AsyncMock(return_value=response)) as call:
        for data in (None,test):
            res=await media.generate(e,dict(request_id='t',session_id='s'),({},opt,data,'image/png'))
            self.assertEqual(media.find(e,'s',res['images'][0])[2],test)
        self.assertEqual(call.await_args.args[1],'images/edits')
        self.assertAlmostEqual(ledger.total('t')['usd'],.001)
        with self.assertRaises(ValueError):media.find(e,'other',res['images'][0])

 async def test_multi_rule(self):
    item=dict(self.item,run_id='123',name='other')
    for text in ['数据同步成功','数据同步完成']:
        inv.learn(self.w,item,self.data('123',[text]),text)
    self.assertEqual(len(self.w.get('rules')[item['id']]['patterns']),2)
    d=AsyncMock();d.call.return_value=self.data('123',['数据同步成功'])
    self.assertEqual((await inv.reconcile(self.w,d,[item]))[0]['status'],'success')
