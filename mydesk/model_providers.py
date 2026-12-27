"""User-confirmed OpenAI-compatible providers, separate from the Codex host connection."""
import asyncio
import json
import re
from urllib.parse import urlsplit
from uuid import uuid4

from .assistant_api import api, configured, OPENAI_ROUTER, MODEL_METER
from .assistant_store import encode, DEFAULTS
from .billing import METER
from .dsh_transport import ORIGINS
from .conversation_memory import sensitive

MODEL = re.compile(r'[a-zA-Z0-9_.:/@-]{1,128}')
HOST = re.compile(r'(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{1,62}')
CUSTOM = re.compile(r'extra_[a-f0-9]{20}')


def setup(db):
    db.execute('''CREATE TABLE IF NOT EXISTS extra_providers(
        owner TEXT NOT NULL, identifier TEXT NOT NULL, title TEXT NOT NULL, base TEXT NOT NULL,
        catalog TEXT NOT NULL, PRIMARY KEY(owner, identifier), UNIQUE(owner, base))''')


def proposal(text, name=''):
    raw=re.search(r'https://[A-Za-z0-9.-]+(?::443)?(?:/[A-Za-z0-9_-]*)*',text)
    address=raw[0].rstrip('/') if raw else ''
    host=urlsplit(address).hostname if address else ''
    if not isinstance(name,str) or not name or name not in text or sensitive(name):
        m=re.search(r'(?:接入|添加|配置|对接|新增)(?:一个|新的)?\s*([a-zA-Z][\w.-]{1,29})(?:模型|[，,。 \n]|$)',text)
        name=m[1] if m and m[1].lower() not in ('http','https','api') else host
    return dict(name=(name or '')[:32],base_url=address[:256])


def registered(engine):
    with engine.store.connect() as db:
        return {r[0]:dict(name=r[1],base_url=r[2],catalog=json.loads(r[3])) for r in
                db.execute('SELECT identifier,title,base,catalog FROM extra_providers WHERE owner=? ORDER BY rowid',(engine.user,))}


def valid_url(address):
    try:
        u=urlsplit(address)
        host=u.hostname
        if (u.scheme!='https' or not host or not HOST.fullmatch(host)
                or host.endswith(('.local','.localhost','.internal','.arpa'))
                or host in {urlsplit(v).hostname for v in ORIGINS.values()} or u.port not in (443,None)
                or u.username is not None or u.password is not None or u.fragment or u.query
                or not re.fullmatch(r'(?:/[A-Za-z0-9_-]+)*',u.path)):
            raise ValueError
    except (ValueError,TypeError):
        raise ValueError('请核对其他厂商的公开 HTTPS 接口地址，不要填写登录信息、参数或已有官方线路。') from None
    return host


async def call(cfg,path,body=None):
    """No inherited proxy, ambient OpenAI credentials or redirects on another origin."""
    valid_url(cfg['base_url'])
    token=OPENAI_ROUTER.set(None)
    try:
        data=await api(cfg,path,body=body)
        if not isinstance(data,dict) or cfg['api_key'] in json.dumps(data,ensure_ascii=False):
            raise ValueError('接口返回内容含敏感信息，已拦截')
        return data
    finally:
        OPENAI_ROUTER.reset(token)


async def verify(cfg):
    """Check text separately so a chat-only model stays usable. Probe never executes tools."""
    base={'model':cfg['model'],'messages':[dict(role='user',content='Reply with only OK.')],'stream':False}
    try:
        msg=(await call(cfg,'chat/completions',base))['choices'][0]['message']
        if not isinstance(msg.get('content'),str) or not msg['content'].strip():raise KeyError
    except (KeyError,IndexError,TypeError,AttributeError):
        raise ValueError('未通过对话测试，请检查模型名称和 Chat Completions 兼容性。') from None
    schema=dict(name='check_connection',description='Confirm availability. No external action.',
                parameters={'type':'object','properties':{},'required':[]})
    test=dict(base,tools=[dict(type='function',function=schema)],
              messages=[dict(role='user',content='Call check_connection once with an empty object.')])
    try:
        msg=(await call(cfg,'chat/completions',test))['choices'][0]['message']
        call_data=msg['tool_calls'][0]
        fn=call_data['function']
        return bool(call_data.get('id') and fn['name']=='check_connection' and json.loads(fn['arguments'])=={})
    except (KeyError,IndexError,TypeError,AttributeError,ValueError):
        return False


async def add(engine,data):
    base=data.get('base_url')
    label=data.get('name')
    key=data.get('api_key')
    chosen=data.get('model','')
    if (not isinstance(base,str) or not isinstance(label,str) or not 1<=len(label.strip())<=32
            or label.strip().casefold() in ('openai','deepseek','codex') or sensitive(label)
            or not re.fullmatch(r'[\w .()（）-]+',label.strip()) or not isinstance(chosen,str)
            or chosen and not MODEL.fullmatch(chosen)):
        raise ValueError('请检查厂商名称、地址和可选型号')
    base=base.strip().rstrip('/').removesuffix('/chat/completions').removesuffix('/models').rstrip('/')
    host=valid_url(base)
    if data.get('confirmed_host')!=host:
        raise ValueError('请在手机确认密钥接收域名')
    if not isinstance(key,str) or len(key)<6 or key in label or key in base or key in data['base_url'] or key in chosen:
        raise ValueError('请单独填写目标厂商的密钥')
    rec=registered(engine)
    existing=next((k for k,x in rec.items() if x['base_url']==base),None)
    if any(other!=existing and r['name'].casefold()==label.strip().casefold() for other,r in rec.items()):
        raise ValueError('已有同名厂商，请更换名称')
    if existing and existing!=data.get('replace_id'):
        raise ValueError('这个地址已存在，请从已有连接中更新')
    if data.get('replace_id') and not existing:
        raise ValueError('更换域名请单独添加一个新连接')
    if not existing and len(rec)>=12:raise ValueError('最多添加 12 个自定义厂商')
    ident=existing or 'extra_'+uuid4().hex[:20]
    for p in [*ORIGINS,*rec]:
        if p!=ident and engine.store.settings(engine.credential_id(p),secret=True).get('api_key')==key:
            raise ValueError('请使用该厂商专用的密钥，不要跨厂商复用')
    cfg=configured(DEFAULTS,dict(base_url=base,model=chosen or 'initial',api_key=key,proxy=''))
    try:
        async with asyncio.timeout(42):
            models=[]
            try:
                found=await call(cfg,'models')
                for row in found.get('data',[]):
                    m=row.get('id') if isinstance(row,dict) else ''
                    if isinstance(m,str) and MODEL.fullmatch(m) and not sensitive(m) and m not in models:
                        models.append(m)
                    if len(models)>=80:break
            except (ValueError,TypeError):
                if not chosen:raise ValueError('未能获取模型，请核对连接或手填兼容的模型名称。') from None
            if not chosen:
                candidates=[m for m in models if not re.search(r'embedd|tts|whisper|audio|image|vision-only|rerank|moderation|video',m,re.I)]
                if not candidates:raise ValueError('未找到对话型号，请手填可用的模型名称')
                chosen=candidates[0]
            cfg['model']=chosen
            level=await verify(cfg)
    except TimeoutError:
        raise ValueError('厂商测试超时，未更改连接') from None
    if engine.active and existing:raise ValueError('请等待当前对话任务完成后重试')
    catalog={chosen:level}
    catalog.update({m:None for m in models if m!=chosen})
    engine.store.save(engine.user+'::'+ident,cfg)
    with engine.store.connect() as db:
        db.execute('INSERT OR REPLACE INTO extra_providers VALUES(?,?,?,?,?)',
                   (engine.user,ident,label.strip(),base,json.dumps(catalog)))
    return '连接已验证 · '+chosen+(' 支持工具调用' if level else ' 仅通过对话测试，工具不可用')


def remove(engine,identifier):
    if identifier not in registered(engine):raise ValueError('厂商已移除')
    if engine.selected()==identifier:raise ValueError('请先选择其他默认模型')
    if engine.active:raise ValueError('请等待当前对话结束')
    with engine.store.connect() as db:
        db.execute('DELETE FROM credentials WHERE user=?',(engine.credential_id(identifier),))
        db.execute('DELETE FROM extra_providers WHERE owner=? AND identifier=?',(engine.user,identifier))


async def ensure(engine,ident,cfg):
    item=registered(engine).get(ident,{})
    if not item or item['base_url']!=cfg['base_url'] or cfg['model'] not in item['catalog']:
        raise ValueError('厂商或模型已变化，请重新选择')
    capability=item['catalog'][cfg['model']]
    if capability is None:
        capability=await verify(cfg)
        item['catalog'][cfg['model']]=capability
        with engine.store.connect() as db:
            db.execute('UPDATE extra_providers SET catalog=? WHERE owner=? AND identifier=?',
                       (json.dumps(item['catalog']),engine.user,ident))
    return capability


async def chat(task,cfg,tools,meter,progress,more):
    """OpenAI-compatible chat with explicit tool result receipts. No native host or credential access."""
    from .public_timeline import PublicTimeline
    from .dsh_tools import clean
    messages=[dict(role='system',content=task['system']),dict(role='user',content=task['prompt'])]
    for _ in range(64):
        if more and (extra:=more()):messages.append(dict(role='user',content=extra))
        schemas=[dict(type='function',function=dict(name=s['name'],description=s['description'],
                 parameters=s['inputSchema'])) for s in tools.schemas if s['name'] in tools.visible()]
        body=dict(model=cfg['model'],messages=messages,stream=False)
        if cfg['has_tools'] and schemas:body['tools']=schemas
        meter()
        override=MODEL_METER.set(None)
        previous=METER.get()
        token=METER.set((lambda m,u: previous(cfg['provider']+'/'+m,u)) if previous else None)
        try:
            result=await call(cfg,'chat/completions',body)
            message=result['choices'][0]['message']
            if not isinstance(message,dict):raise TypeError
        except (KeyError,IndexError,TypeError):
            raise ValueError('厂商响应不符合 Chat Completions 格式') from None
        finally:
            MODEL_METER.reset(override)
            METER.reset(token)
        content=message.get('content') or ''
        if not isinstance(content,str):raise ValueError('厂商回复格式异常')
        if content:progress('正在回复',content[:18000])
        calls=message.get('tool_calls')
        if not calls:
            if not content.strip():raise ValueError('厂商没有返回正文')
            return content[:18000]
        if not cfg['has_tools'] or not isinstance(calls,list) or len(calls)>12:
            raise ValueError('此模型未通过工具验证或单次工具过多')
        messages.append(dict(role='assistant',content=content[:18000],tool_calls=calls))
        for entry in calls:
            fn=entry.get('function',{})
            name=fn.get('name')
            cid=entry.get('id')
            if not isinstance(cid,str) or not cid or not isinstance(name,str) or name not in tools.visible():
                raise ValueError('模型选择了未启用的工具')
            if isinstance(progress,PublicTimeline):progress.start(cid,tools.label(name))
            try:
                response=await tools.invoke(name,json.loads(fn['arguments']))
            except (ValueError,KeyError,TypeError):
                response={'error':'工具请求未通过校验'}
            if isinstance(progress,PublicTimeline):progress.end(cid,not (isinstance(response,dict) and response.get('error')))
            messages.append(dict(role='tool',tool_call_id=cid,content=encode(clean(response))[:16000]))
    raise ValueError('本阶段模型调用已达上限')
