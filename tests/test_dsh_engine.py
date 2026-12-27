import asyncio
import base64
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import AsyncMock,patch
from uuid import uuid4

from mydesk.steward import Watch
from mydesk.steward_chat import Operator


class Jobs(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        from mydesk.dsh_engine import Engine
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root=Path(self.tmp.name)
        self.w=Watch(root,{})
        self.addCleanup(self.w.db.close)
        self.rt=AsyncMock()
        self.rt.config={'timezone':'Asia/Shanghai'}
        self.rt.snapshot.return_value={'reminders':[],'tasks':[],'inbox':{},'feeds':{},'attention':[]}
        self.a=Operator(self.rt,root,self.w)
        self.a.store.save('me',dict(model='model-a',proxy='',api_key='sample-not-real',base_url='https://api.openai.com/v1'))
        self.engine=Engine(self.a,'me',root)
        self.addAsyncCleanup(self.engine.close)
        self.run=self.enterContext(patch('mydesk.dsh_engine.run_harness',new_callable=AsyncMock))
        self.run.return_value='你好，测试'
        self.body={'request_id':uuid4().hex,'text':'介绍一下自己','provider':'openai'}

    async def call(self,action='start',**kwargs):
        return await self.engine.request(action,kwargs)

    async def wait(self,job,statuses=('done','failed','cancelled','approval')):
        for _ in range(160):
            row=await self.call('progress',request_id=job['request_id'])
            if row['state'] in statuses:return row
            await asyncio.sleep(.025)
        self.fail('task timeout: '+str(row))

    async def test_voice_roundtrip(self):
        audio=base64.b64encode(b'1234ftypvoice-test').decode()
        body=dict(request_id=uuid4().hex,provider='openai',audio=audio,voice_seconds=6,waveform='1234abcd')
        with self.assertRaisesRegex(ValueError,'波形'):
            await self.call(**dict(body,waveform='f'*41))
        text='检查刚才的项目，不要重启'
        with patch('mydesk.agent_voice.interpret',AsyncMock(return_value=(text,''))) as listen:
            job=await self.call(**body)
            done=await self.wait(job)
            self.assertEqual(done['state'],'done',done)
            self.assertEqual(done['text'],text)
            self.assertEqual((await self.call(**body))['voice_id'],body['request_id'])
            listen.assert_awaited_once()
            self.run.assert_awaited_once()
        sid=job['session_id']
        msg=self.a.store.history('me',sid)['messages'][0]
        self.assertEqual((msg['voice_id'],msg['voice_seconds']),(body['request_id'],6))
        self.assertEqual(job['waveform'],msg['waveform'])
        self.assertEqual(msg['waveform'],body['waveform'])
        self.assertNotIn(audio,json.dumps(done))
        self.assertEqual((await self.call('files',session_id=sid,voice_id=msg['voice_id']))['audio'],audio)
        with self.assertRaises(ValueError):
            await self.call('files',session_id=uuid4().hex,voice_id=msg['voice_id'])
        with self.a.store.connect() as db:
            self.assertNotIn(b'voice-test',db.execute('select clip from voice_clips').fetchone()[0])
            db.execute('delete from conversations where id=?',(sid,))
            self.assertEqual(db.execute('select count(*) from voice_clips').fetchone()[0],0)

    async def test_voice_question_does_not_execute(self):
        with patch('mydesk.agent_voice.interpret',AsyncMock(return_value=('修改提醒','几点？'))):
            job=await self.call(request_id=uuid4().hex,provider='openai',audio='MTIzNGZ0eXA=',voice_seconds=3)
            self.assertEqual((await self.wait(job))['reply'],'几点？')
            self.run.assert_not_awaited()

    async def test_extended_task_budget(self):
        async def model(path,task,cfg,provider,tools,budget,*args,**kwargs):
            with patch.object(self.w,'consume') as consume,patch.object(self.engine.ledger,'total') as total:
                for count in (32,72,119):
                    total.return_value={'calls':count}
                    budget()
                total.return_value={'calls':120}
                with self.assertRaisesRegex(ValueError,'120'):budget()
                self.assertEqual(consume.call_count,3)
            return '限额验证完成'
        self.run.side_effect=model
        self.assertEqual((await self.wait(await self.call(**self.body)))['reply'],'限额验证完成')

    async def test_program_approval_resume(self):
        from deploy.myagent.host_ops import Broker,sign
        self.w.put('mode','managed')
        broker=Broker(Path(self.tmp.name),b'test')
        async def relay(fields,timeout):return broker.handle(fields)
        async def model(path,task,cfg,provider,tools,*args,**kwargs):
            q=json.loads(task['prompt'])
            i=len(q.get('receipts',[]))
            if i==2:
                self.assertIn('退出码 0',q['receipts'][1]['output'])
                return '第二次检查通过'
            if i:self.assertIn('退出码 1',q['receipts'][0]['output'])
            if i:
                with self.assertRaises(ValueError):
                    await tools.invoke('host_script',dict(phase='inspect',goal='repeat',risk='test',rollback='none',code='date'))
            await tools.invoke('host_script',dict(phase='change' if i else 'inspect',goal='probe',risk='test',rollback='none',code='echo '+str(i)))
            return 'proposed'
        self.run.side_effect=model
        with patch('mydesk.operations.rpc',relay),patch('deploy.myagent.host_script.execute',side_effect=['退出码 1\nfailed','退出码 0\nok']) as run:
            job=await self.call(**self.body)
            rid=job['request_id']
            for i in range(2):
                s=await self.wait(job)
                self.assertEqual(s['progress'],'生产脚本审批',s)
                self.assertEqual('目标：probe\n影响：test',s['reply'])
                self.assertEqual(run.call_count,i)
                aid=s['approval_id']
                await self.call('decision',request_id=rid,approval_id=aid,approve=True,_ops_proof=sign(b'test',rid,aid))
            self.assertEqual((await self.wait(job))['reply'],'第二次检查通过')
            self.assertEqual(run.call_count,2)

    async def test_program_rejected(self):
        self.w.put('mode','managed')
        async def model(path,task,cfg,provider,tools,*args,**kwargs):
            await tools.invoke('host_script',dict(phase='inspect',goal='probe',risk='test',rollback='none',code='date'))
            return 'proposed'
        self.run.side_effect=model
        with patch('mydesk.operations.rpc',AsyncMock(return_value=dict(approval_id='a'*32,description='date'))) as rpc:
            job=await self.call(**self.body)
            s=await self.wait(job)
            await self.call('decision',request_id=job['request_id'],approval_id=s['approval_id'],approve=False)
            self.assertIn('拒绝',(await self.wait(job))['reply'])
            self.assertEqual(rpc.await_count,1)

    async def test_persistent_followup_in_same_thread(self):
        from mydesk.domain import Desk
        from datetime import timedelta
        desk=Desk(Path(self.tmp.name)/'desk.db')
        now=self.w.local()
        row=desk.create_reminder('示例事项',now+timedelta(minutes=1),now)
        async def snapshot():return desk.snapshot(self.w.local())
        async def command(action,p):
            self.assertEqual(action,'reminder/nag')
            return desk.set_nag(p['id'],p['revision'],p['minutes'],self.w.local())
        self.rt.snapshot.side_effect=snapshot
        self.rt.command.side_effect=command
        first=await self.wait(await self.call(**self.body))
        async def plan(*args,**kwargs):
            t=args[4]
            await t.invoke('use_tools',{'group':'personal'})
            await t.invoke('follow_reminder',{'title':'示例事项','minutes':5})
            return '请确认'
        self.run.side_effect=plan
        job=await self.wait(await self.call(**dict(self.body,session_id=first['session_id'],text="如果我没有完成，每隔五分钟提醒我一次",request_id=uuid4().hex)))
        self.assertEqual(job['state'],'done',job.get('reply'))
        self.rt.command.assert_awaited_once()
        self.assertIn('自动批准',str(job['trace']))
        done=job
        self.assertEqual(done.get('outcome'),'verified',done['reply'])
        self.assertEqual((await snapshot())['reminders'][0]['nag_minutes'],5)
        desk.reminder_action(row['id'],'complete',now,revision=row['revision'])
        self.assertEqual((await snapshot())['reminders'],[])
        self.assertIn('elapsed_ms',self.a.store.history('me',first['session_id'])['messages'][-1])
    async def test_single_standard_image_is_automatic(self):
        async def plan(*args,**kwargs):
            await args[4].invoke('image_request',dict(action='generate',prompt='风景'))
            return 'test'
        self.run.side_effect=plan
        with patch('mydesk.agent_media.generate',AsyncMock(return_value={'changed':True,'reply':'模拟结果'})) as generate:
            job=await self.wait(await self.call(**dict(self.body,text='画一张雪山壁纸')))
            self.assertEqual(job['state'],'done',job.get('reply'))
            generate.assert_awaited_once()
            self.assertEqual(generate.await_args.args[2][1]['quality'],'medium')
            self.assertIn('自动批准',str(job['trace']))
            self.assertEqual(self.w.db.execute("select count(*) from events where notify=1").fetchone()[0],0)

    async def test_image_policy_receipt_is_private_and_duplicate_request_is_not_resubmitted(self):
        from mydesk.image_errors import ImageIssue
        async def plan(*args,**kwargs):
            await args[4].invoke('image_request',dict(action='generate',prompt='风景'))
            return 'test'
        self.run.side_effect=plan
        request=dict(self.body,text='画一张雪山壁纸')
        reason='生成结果未通过 OpenAI 安全审核，涉及暴力。'
        error=ImageIssue(reason,'图片接口 HTTP 400 · 请求编号 req_aabbccdd · code=moderation_blocked')
        with patch('mydesk.agent_media.api',side_effect=error) as generate:
            job=await self.wait(await self.call(**request))
            self.assertEqual('failed',job['state'])
            self.assertEqual(reason,job['reply'])
            self.assertIn('req_aabbccdd',job['evidence'])
            self.assertEqual(reason,(await self.call(**request))['reply'])
            self.assertEqual(1,generate.await_count)
            msg=self.a.store.history('me',job['session_id'])['messages'][-1]
            self.assertEqual(reason,msg['text'])
            self.assertIn('moderation_blocked',msg['evidence'])

    async def test_no_image_call_on_rejection(self):
        async def plan(*args,**kwargs):
            await args[4].invoke('image_request',dict(action='generate',prompt='风景',quality='high'))
            return 'test'
        self.run.side_effect=plan
        with patch('mydesk.agent_media.api',new_callable=AsyncMock) as image:
            job=await self.wait(await self.call(**dict(self.body,text='画一幅山水')))
            self.assertEqual(job['state'],'approval',job.get('reply'))
            await self.call('decision',request_id=job['request_id'],approval_id=job['approval_id'],approve=False)
            self.assertEqual((await self.wait(job,('done','failed')))['outcome'],'rejected')
            image.assert_not_awaited()

    async def test_reuse_and_history(self):
        a=await self.call(**self.body)
        b=await self.call(**self.body)
        self.assertEqual(a['session_id'],b['session_id'])
        self.assertEqual((await self.wait(a))['reply'],'你好，测试')
        self.run.assert_awaited_once()
        with self.assertRaises(ValueError):await self.call(**dict(self.body,text='changed'))
        h=self.a.store.history('me',a['session_id'])
        self.assertEqual([m['text'] for m in h['messages']],['介绍一下自己','你好，测试'])
        with self.assertRaises(ValueError):await self.call('progress',request_id='zzzzzzzz')

    async def test_never_fallback(self):
        self.run.side_effect=ValueError('provider unavailable')
        r=await self.wait(await self.call(**self.body))
        self.assertEqual(r['state'],'failed')
        self.assertEqual(self.run.await_count,1)
        self.assertEqual((await self.call('engine'))['provider'],'openai')
        with self.assertRaises(ValueError):await self.call('engine',op='select',provider='deepseek')
        with self.assertRaises(ValueError):await self.call(**dict(self.body,provider='deepseek',request_id=uuid4().hex))

    async def test_provider_boundary(self):
        await self.wait(await self.call(**self.body))
        self.a.store.save('me::deepseek',dict(model='deepseek-flash',api_key='sample-alternate',base_url='https://api.deepseek.com',proxy=''))
        selected=await self.call('engine',op='select',provider='deepseek')
        self.assertNotIn('sample-',str(selected))
        self.assertEqual(selected['provider'],'deepseek')
        sid=self.a.store.history('me',None)['sessions'][0]['id']
        with self.assertRaises(ValueError):
            await self.call(**dict(self.body,session_id=sid,request_id=uuid4().hex,provider='deepseek'))
        other=await self.wait(await self.call(text='新会话',request_id=uuid4().hex,provider='deepseek'))
        self.assertEqual(other['state'],'done')
        self.assertNotIn('介绍一下自己',str(self.run.await_args.args[1]))
        self.assertEqual(self.run.await_args.args[3],'deepseek')

    async def test_observation_and_amend(self):
        gate=asyncio.Event()
        async def observe(*args,**kwargs):
            args[6]('正在回复','部分')
            await gate.wait()
            return '第一轮' if self.run.await_count==1 else '按补充要求完成'
        self.run.side_effect=observe
        r=await self.call(**self.body)
        rid=r['request_id']
        await asyncio.sleep(.15)
        self.assertIn('部分',str(await self.call('progress',request_id=rid)))
        await self.call('amend',request_id=rid,text='再看一次',amend_id=uuid4().hex)
        gate.set()
        self.assertEqual((await self.wait(r))['reply'],'按补充要求完成')
        self.assertIn('再看一次',str(self.run.await_args))

    async def test_cancel(self):
        async def block(*args,**kwargs):
            await asyncio.Event().wait()
        self.run.side_effect=block
        r=await self.call(**self.body)
        await asyncio.sleep(.1)
        self.assertEqual((await self.call('engine'))['active']['request_id'],r['request_id'])
        await self.call('interrupt',request_id=r['request_id'])
        self.assertEqual((await self.wait(r))['state'],'cancelled')
        self.assertIsNone((await self.call('engine'))['active'])

    async def test_no_false_receipts_for_live_changes(self):
        self.run.return_value='已重启全部服务。'
        r=await self.wait(await self.call(**dict(self.body,text='把所有服务器都重启')))
        self.assertNotIn('已重启全部服务',r['reply'])
        self.assertFalse(r['changed'])
        self.rt.command.assert_not_called()

    async def test_doesnt_suppress_reported_history(self):
        self.run.return_value='网站已恢复，这是上一次的记录。'
        r=await self.wait(await self.call(**dict(self.body,text='昨晚网站有没有异常')))
        self.assertIn('网站已恢复',r['reply'])

    async def test_detached_reconnect_uses_last_reservation(self):
        first=await self.call(**self.body)
        result=await self.wait(first)
        self.assertEqual((await self.call('progress',request_id=first['request_id']))['reply'],result['reply'])
        data=await self.call('engine')
        self.assertIsNone(data['active'])
        self.assertNotIn('sample-not-real',str(data))

    async def test_imprecise_time_cannot_silently_create_reminder(self):
        async def wrong(*args,**kwargs):
            await args[4].invoke('change_reminder',dict(action='create',title='开会',time='明天 10:00'))
            return '任务待核实'
        self.run.side_effect=wrong
        r=await self.wait(await self.call(**dict(self.body,text='提醒我开会')))
        self.assertEqual(r['state'],'approval')
        self.rt.command.assert_not_called()
        await self.call('decision',request_id=r['request_id'],approve=False,approval_id=r['approval_id'])
        self.assertFalse((await self.wait(r,('done',)))['changed'])

    async def test_steps_and_agenda_keep_fast_paths(self):
        self.rt.command.return_value={'status':'queued'}
        for text in ('微信步数直接提交一次6256步','我今天要做什么'):
            r=await self.wait(await self.call(**dict(self.body,text=text,request_id=uuid4().hex)))
            self.assertEqual(r['state'],'done')
        self.rt.command.assert_awaited_once_with('wxstep/submit',dict(steps=6256,standalone=True))
        self.run.assert_not_awaited()

    async def test_native_decision_binding(self):
        seen=[]
        async def check(*args,**kwargs):
            for command in ('echo first','echo second'):
                seen.append(await args[4].native_approval('bash',dict(command=command)))
            return 'checked'
        self.run.side_effect=check
        first=await self.wait(await self.call(**self.body))
        self.assertNotIn('echo first',first['reply'])
        self.assertIn('运行本次任务的命令',first['reply'])
        rid=first['request_id']
        await self.call('decision',request_id=rid,approve=False,approval_id=first['approval_id'])
        second=await self.wait(first)
        self.assertNotIn('echo second',second['reply'])
        with self.assertRaises(ValueError):
            await self.call('decision',request_id=rid,approve=True,approval_id=first['approval_id'])
        await self.call('decision',request_id=rid,approve=True,approval_id=second['approval_id'],_ops_proof='test-only')
        self.assertEqual((await self.wait(first,('done','failed')))['state'],'done')
        self.assertEqual(seen,[False,True])

    async def test_approval_is_single_use(self):
        self.rt.snapshot.return_value['reminders']=[dict(id='a',title='开会',revision='v1')]
        async def change(*args,**kwargs):
            await args[4].invoke('change_reminder',dict(action='cancel',title='开会'))
            return '请求删除'
        self.run.side_effect=change
        self.rt.command.return_value=dict(id='a',title='开会',remind_at='2030-01-01T00:00:00Z')
        r=await self.wait(await self.call(**dict(self.body,text='删除开会提醒')))
        self.assertEqual(r['state'],'approval')
        self.rt.command.assert_not_called()
        await self.call('decision',request_id=r['request_id'],approve=True,approval_id=r['approval_id'])
        self.assertEqual((await self.wait(r,('done','failed')))['state'],'done')
        with self.assertRaises(ValueError):await self.call('decision',request_id=r['request_id'],approve=True,approval_id=r['approval_id'])
        self.rt.command.assert_awaited_once()

    async def test_attachments(self):
        with self.assertRaises(ValueError):
            await self.call(**dict(self.body,attachment=dict(name='../bad',mime='text/plain',data='YQ==')))
        r=await self.wait(await self.call(**dict(self.body,attachment=dict(name='a.txt',mime='text/plain',
            data=base64.b64encode('test text'.encode()).decode()))))
        self.assertEqual(r['state'],'done')
        self.assertIn('test text',str(self.run.await_args.args[1]))
