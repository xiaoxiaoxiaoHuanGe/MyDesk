"""User-approved OpenAI Image API requests. Results stay in the owning conversation."""
import base64,re
from uuid import uuid4
import aiohttp
from .assistant_api import api
from .image_errors import ImageIssue
from .agent_four import profile

def initialize(db):
    db.execute('CREATE TABLE IF NOT EXISTS agent_images(id TEXT PRIMARY KEY, owner TEXT,session TEXT,prompt TEXT,data BLOB,created INTEGER)')
    db.execute('CREATE INDEX IF NOT EXISTS agent_images_scope ON agent_images(owner,session,created)')

def find(engine,sid,ident=''):
    if ident and not re.fullmatch('[a-f0-9]{8,32}',ident):raise ValueError('图片编号无效')
    with engine.store.connect() as db:
        engine.store._context(db,engine.user,sid)
        rows=db.execute("SELECT id,prompt,data FROM agent_images WHERE owner=? AND session=? AND id LIKE ? ORDER BY rowid DESC LIMIT 2",(engine.user,sid,ident+'%')).fetchall()
    if not rows or ident and len(rows)!=1:raise ValueError('当前对话没有唯一匹配图片')
    return tuple(rows[0])

def pricing(usage):
    details=usage.get('input_tokens_details') or {}
    inp=int(usage.get('input_tokens') or 0)
    out=int(usage.get('output_tokens') or 0)
    txt=int(details.get('text_tokens') or 0)
    img=int(details.get('image_tokens') or 0)
    cache=details.get('cached_tokens_details') or {}
    ct=int(cache.get('text_tokens') or 0);ci=int(cache.get('image_tokens') or 0)
    if not out or inp!=txt+img or not 0<=ct<=txt or not 0<=ci<=img or int(details.get('cached_tokens',ct+ci) or 0)!=ct+ci:
        return inp,out,0,None
    return inp,out,ct+ci,((txt-ct)*5+ct*1.25+(img-ci)*8+ci*2+out*30)/1000000

def plan(engine,turn,params,attachment):
    config=engine.config('openai')
    if config['base_url'].rstrip('/')!='https://api.openai.com/v1':raise ValueError('图片仅支持 OpenAI 官方端点')
    opt=profile(engine.watch)['image_config'].copy()
    for key in ('model','quality','size','n'):
        if key in params:opt[key]=params[key]
    if opt['n'] not in (1,2,4):raise ValueError('请指定 1、2 或 4 张')
    if opt['quality']=='auto':opt['quality']='medium'
    opt['model']='gpt-image-2.6-'+opt['model']
    prompt=params['prompt'].strip()
    raw=None
    origin='文字生成'
    mime='image/png'
    if attachment and attachment.get('mime') in ('image/png','image/jpeg'):
        raw=base64.b64decode(attachment['data'],validate=True)
        mime=attachment['mime']
        origin='编辑本轮附件'
    elif params.get('source') or params.get('action') in ('edit','regenerate'):
        ident,original,image=find(engine,turn['session_id'],params.get('source','').strip('#'))
        if params.get('action')=='regenerate':
            prompt=original;origin='重新生成 #'+ident[:8]
        else:raw=image;origin='编辑 #'+ident[:8]
    if not prompt or len(prompt)>3000 or any(not x.isprintable() and x!='\n' for x in prompt):raise ValueError('请使用有效图片描述')
    opt.update(prompt=prompt,output_format='png')
    summary=(f"OpenAI · {origin} · {opt['model']}\n{opt['size']} · {opt['quality']} · {opt['n']} 张\n"
             "将向 OpenAI 发送以下描述和选定的图片。按实际用量付费，输出每千 Token 约 $0.03，输入另计。\n"+prompt)
    return summary,(config,opt,raw,mime)

async def generate(engine,turn,packet):
    config,opt,raw,mime=packet
    if raw:
        def edit_form():
            form=aiohttp.FormData()
            for k,v in opt.items():form.add_field(k,str(v))
            form.add_field('image',raw,filename='source.png' if mime=='image/png' else 'source.jpg',content_type=mime)
            return form
        result=await api(config,'images/edits',form_factory=edit_form)
    else:
        result=await api(config,'images/generations',body=opt)
    w=engine.watch
    w.db.execute('INSERT INTO token_usage VALUES (?,?,?,?,?,?,?)',(w.day(),turn['request_id'],opt['model'],*pricing(result.get('usage') or {})))
    ids=[]
    with engine.store.connect() as db:
        for item in (result.get('data') or [])[:opt['n']]:
            try:b=base64.b64decode(item['b64_json'],validate=True)
            except (KeyError,ValueError,TypeError):continue
            if not b.startswith(b'\x89PNG\r\n\x1a\n') or len(b)>16000000:continue
            key=uuid4().hex
            db.execute('INSERT INTO agent_images VALUES(?,?,?,?,?,?)',(key,engine.user,turn['session_id'],opt['prompt'],b,w.now()))
            ids.append(key)
    if not ids:raise ImageIssue('未收到可保存的 PNG，未自动重试，请先核对用量。','图片接口 · 未收到有效图片')
    return dict(reply='已生成 '+str(len(ids))+' 张图片。',images=ids,changed=True,outcome='verified' if len(ids)==opt['n'] else 'partial')
