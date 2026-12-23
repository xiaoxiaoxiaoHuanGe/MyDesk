import unittest,tempfile,hashlib
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock
from mydesk.steward import Watch
from mydesk.domain import Desk
from mydesk.inbox import Inbox
from mydesk.steward_link import receive,DeskTools
from mydesk import autopilot as auto

class Decision(unittest.IsolatedAsyncioTestCase):
 def setUp(self):
    t=tempfile.TemporaryDirectory();self.addCleanup(t.cleanup)
    self.path=Path(t.name);self.w=Watch(self.path,{})
    self.w.put('mode','managed')
    self.addCleanup(self.w.db.close)
 def test_versions(self):
    choices=auto.latest(['gpt-6.2-sol','gpt-6.3-sol-healthcare','gpt-6.10-sol','gpt-6.9-sol','gpt-7-astra-preview','gpt-6-luna','gpt-5.6-luna','gpt-7.5-sol-2026-10-11'])
    self.assertEqual(choices,{'sol':'gpt-6.10-sol','luna':'gpt-6-luna'})
 def test_image(self):
    base=dict(n=1,quality='medium',model='gpt-image-2.6-flare')
    for q,params,ok in [('画一张雪山壁纸',base,True),('可以画图吗',base,False),('画两张山水',base,False),('画一张高清壁纸',base,False),('画一张图',dict(base,n=2),False),('画一张图',dict(base,quality='high'),False)]:
        self.assertEqual(auto.picture(q,params),ok)
 def test_risk(self):
    for name in ('live_change','dns_delete','container_action','image_request','approval','patch_project'):
        self.assertFalse(auto.routine(self.w,name,{},'同意'))
    self.assertTrue(auto.routine(self.w,'follow_reminder',{'minutes':5},'如果没完成，每隔五分钟提醒我'))
    self.assertFalse(auto.routine(self.w,'follow_reminder',{'minutes':1},'每隔五分钟提醒我'))
    self.assertTrue(auto.routine(self.w,'alert_policy',{'level':'important'},'以后小问题别通知我'))
    self.assertFalse(auto.routine(self.w,'alert_policy',{'level':'all'},'以后小问题别通知我'))
    self.w.cfg['paused']=True
    self.assertFalse(auto.routine(self.w,'follow_reminder',{'minutes':5},'每隔5分钟提醒我'))
 async def test_archive(self):
    inbox=Inbox(Desk(self.path/'test.db'))
    rt=SimpleNamespace(inbox=inbox,publish=AsyncMock())
    desk=DeskTools(rt)
    w=self.w
    id=w.event('decision:12345678','MyAgent · 等待审批','请确认','待确认',notify=True)
    row=w.db.execute('SELECT * FROM events WHERE id=?',(id,)).fetchone()
    key=hashlib.sha256((id+'待确认'+str(row['t'])).encode()).hexdigest()
    msg=dict(id=key,title='MyAgent · 等待审批 · 待确认',detail='测试')
    receive(inbox,msg)
    receive(inbox,dict(msg,id='b'*64))
    auto.settle(w,row,'已拒绝')
    await auto.flush(w,desk)
    with inbox.desk.connect() as db:
        self.assertEqual(1,db.execute('select count(*) from inbox_messages where archived_at is not null and read_at is not null').fetchone()[0])
        self.assertEqual(1,db.execute('select count(*) from inbox_messages where archived_at is null').fetchone()[0])
    rt.publish.assert_awaited_once()

 async def test_persisted_model_upgrade(self):
    from unittest.mock import patch,Mock
    from mydesk.billing import effort
    st=Mock()
    st.settings.return_value={'configured':True}
    w=self.w
    w.put('reasoning:gpt-6.2-sol','high')
    e=SimpleNamespace(watch=w,active={},store=st,router=None,credential_id=lambda p:p,
       config=lambda p:dict(model='gpt-6.2-sol' if p=='openai' else 'deepseek-v4-pro'))
    with patch('mydesk.assistant_api.api',AsyncMock(return_value=dict(data=[dict(id='gpt-6.4-sol'),dict(id='gpt-7-sol-preview'),dict(id='gpt-6.1-sol')]))):
        await auto.discover(e)
    st.save.assert_called_once()
    self.assertEqual(st.save.call_args.args[1]['model'],'gpt-6.4-sol')
    self.assertEqual(auto.menu(w,'openai'),['gpt-6.4-sol'])
    self.assertEqual(effort(w,'gpt-6.4-sol'),'high')
 async def test_stale_delivery_after_approval(self):
    inbox=Inbox(Desk(self.path/'test.db'))
    desk=DeskTools(SimpleNamespace(inbox=inbox,publish=AsyncMock()))
    await desk(dict(op='archive_decisions',keys=['c'*64]))
    self.assertFalse(receive(inbox,dict(id='c'*64,title='等待确认',detail='x')))
    self.assertTrue(receive(inbox,dict(id='d'*64,title='等待确认',detail='x')))
    with inbox.desk.connect() as db:
        self.assertEqual(db.execute('select count(*) from inbox_messages').fetchone()[0],1)
