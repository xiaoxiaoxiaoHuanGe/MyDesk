"""Bounded HTTP client for a user's selected OpenAI-compatible service."""
import asyncio
import base64
import binascii
import ipaddress
import json
import logging
import re
import socket
import unicodedata
from contextvars import ContextVar
from contextlib import asynccontextmanager
from urllib.parse import urlsplit

import aiohttp

from .assistant_store import DEFAULTS
from .image_errors import ImageIssue, image_http_error, request_id

MODEL_METER = ContextVar('myagent_meter', default=None)
OPENAI_ROUTER = ContextVar('myagent_openai_routes',default=None)


def configured(values, payload):
    selected = {key:payload.get(key,values[key]) for key in DEFAULTS}
    if any(not isinstance(value,str) for value in selected.values()):
        raise ValueError('模型设置无效')
    address = selected['base_url'] = selected['base_url'].strip().rstrip('/')
    try:
        url = urlsplit(address)
        valid = (url.scheme=='https' and url.hostname and url.username is None and url.password is None
                 and not url.query and not url.fragment and url.port in (443,None)
                 and not re.search(r'[\s\\\x00-\x1f]',address) and len(address)<=512
                 and re.fullmatch(r'[a-zA-Z0-9.-]+',url.hostname)
                 and '.' in url.hostname and not url.hostname.endswith(('.local','.localhost','.internal','.'))
                 and re.fullmatch(r'(?:/[A-Za-z0-9_-]+)*',url.path))
    except ValueError:
        valid = False
    if not valid:
        raise ValueError('请填写有效的 HTTPS API 地址，如 https://api.openai.com/v1')
    try:
        literal = ipaddress.ip_address(url.hostname)
    except ValueError:
        literal = None
    if literal and not literal.is_global:
        raise ValueError('模型地址需要使用公共服务域名')
    if selected['proxy'] not in ('', DEFAULTS['proxy']):
        raise ValueError('请选择服务器代理或直连')
    if not re.fullmatch(r'[A-Za-z0-9_.:/@-]{1,160}', selected['model']):
        raise ValueError('请填写有效的模型名')
    key = payload.get('api_key')
    if not key and address != values['base_url']:
        raise ValueError('修改 API 地址时请重新填写密钥')
    if not key:
        key=values.get('api_key')
    if not isinstance(key,str) or not re.fullmatch(r'[\x21-\x7e]{1,1024}',key):
        raise ValueError('请先在设置 → AI 助手中填写 API Key')
    return dict(selected, api_key=key)


class PublicResolver(aiohttp.resolver.ThreadedResolver):
    async def resolve(self,host,port=0,family=socket.AF_INET):
        addresses = await super().resolve(host,port,family)
        if any(not ipaddress.ip_address(addr['host']).is_global for addr in addresses):
            raise ValueError('模型地址需要使用公共服务域名')
        return addresses


@asynccontextmanager
async def model_request(config, path, *, router, timeout, body=None, form=None, form_factory=None, stream=False):
    """Retry connection establishment only, never a sent POST or a partly read response."""
    image = path in ('images/generations','images/edits')
    method = 'GET' if body is None and form is None and form_factory is None else 'POST'
    headers = {'Authorization':'Bearer '+config['api_key']}
    url = config['base_url'].rstrip('/')+'/'+path
    proxy = router.select(config) if router else config['proxy']
    for attempt in range(2):
        connecting = sent = received = False
        rid = ''
        trace = aiohttp.TraceConfig()

        async def starting(*_):
            nonlocal connecting
            connecting=True

        async def connected(*_):
            nonlocal connecting
            connecting=False

        async def sending(*_):
            nonlocal sent
            sent=True

        trace.on_connection_create_start.append(starting)
        trace.on_connection_create_end.append(connected)
        trace.on_request_headers_sent.append(sending)
        try:
            connector = aiohttp.TCPConnector(resolver=PublicResolver())
            async with aiohttp.ClientSession(connector=connector, cookie_jar=aiohttp.DummyCookieJar(),
                                             timeout=timeout,trace_configs=[trace],
                                             read_bufsize=262144 if stream else 65536) as session:
                # FormData is single-use. An edit builds a new form from the same in-memory bytes.
                data = form_factory() if form_factory is not None else form
                async with session.request(method,url,headers=headers,json=body,data=data,
                                           proxy=proxy or None, allow_redirects=False) as response:
                    received=True
                    if image:
                        rid=request_id(response.headers)
                        if not 200 <= response.status < 300:
                            raise await image_http_error(response)
                    yield response
                    return
        except (aiohttp.ClientError, OSError, asyncio.TimeoutError) as exc:
            unsent = not (sent or received) and (connecting or isinstance(exc, (
                aiohttp.ClientConnectorError, aiohttp.ClientHttpProxyError, aiohttp.ConnectionTimeoutError)))
            if (unsent and attempt==0 and router and form is None
                    and hasattr(router,'alternate') and not isinstance(exc,aiohttp.ClientSSLError)):
                backup = await router.alternate(config,proxy)
                if backup and backup != proxy:
                    logging.warning('OpenAI %s: connect failed before send (%s), trying one alternate',
                                    'image' if image else 'model',type(exc).__name__)
                    proxy=backup
                    continue
            if image:
                if unsent:
                    note='连接失败，图片请求未发送。'
                else:
                    reason='等待图片超时' if isinstance(exc,TimeoutError) else '图片连接中断'
                    note=reason+'，请求可能已送达。为避免重复计费，未自动重试。'
                if attempt:note='已自动切换一次线路。'+note
                evidence='图片接口 · '+('建立连接失败' if unsent else reason)
                if rid:evidence+=' · 请求编号 '+rid
                raise ImageIssue(note,evidence) from None
            if stream:
                if not unsent:
                    raise ValueError('模型连接中断，未重复提交请求。') from None
                note='已换线，但仍无法连接所选模型。' if attempt else '所选模型连接失败，请检查线路。'
                raise ValueError(note+'未切换模型。') from None
            raise ValueError('无法连接模型接口，请检查服务地址和服务器代理') from None


async def api(config, path, *, body=None, form=None, form_factory=None):
    meter=MODEL_METER.get()
    if meter is not None and path != 'models':
        meter()
    is_image=path in ('images/generations','images/edits')
    timeout = aiohttp.ClientTimeout(total=300 if is_image else 40,connect=12)
    try:
        async with model_request(config,path,router=OPENAI_ROUTER.get(),timeout=timeout,
                                 body=body,form=form,form_factory=form_factory) as response:
            if response.status in (401,403):
                raise ValueError('模型接口拒绝访问，请检查密钥和权限')
            if response.status==429:
                raise ValueError('模型额度不足或请求过于频繁')
            if not 200 <= response.status < 300:
                raise ValueError(f'模型接口返回 HTTP {response.status}，请检查服务地址和模型')
            data = bytearray()
            async for chunk in response.content.iter_chunked(16384):
                data.extend(chunk)
                if len(data)>(88 if is_image else 2)*1024*1024:
                    if is_image:
                        raise ImageIssue('图片响应过大，未自动重试，请先核对用量。','图片接口 · 响应超出接收上限')
                    raise ValueError('模型接口返回内容过大')
        result = json.loads(data)
    except (aiohttp.ClientError, OSError, asyncio.TimeoutError):
        raise ValueError('无法连接模型接口，请检查服务地址和服务器代理') from None
    except (UnicodeError, json.JSONDecodeError, RecursionError):
        if is_image:
            raise ImageIssue('图片接口返回内容不完整，未自动重试，请先核对用量。','图片接口 · 响应格式异常') from None
        raise ValueError('模型接口未返回有效 JSON') from None
    if not isinstance(result,dict) or config['api_key'].encode() in data and len(config['api_key'])>8:
        if is_image:
            raise ImageIssue('图片响应异常，未自动重试，请先核对用量。','图片接口 · 响应校验失败')
        raise ValueError('模型接口返回数据异常')
    from .billing import METER
    if METER.get() and path in ('responses','chat/completions'):
        METER.get()(config['model'],result.get('usage'))
    return result


async def complete(config, instruction, prompt):
    body = dict(model=config['model'], messages=[
        {'role':'system','content':instruction},
        {'role':'user','content':prompt},
    ])
    result = await api(config,'chat/completions',body=body)
    try:
        answer = result['choices'][0]['message']['content'].strip()
        if not answer or result['choices'][0].get('finish_reason') in ('length','content_filter'):
            raise ValueError('模型未完整回答，请重试')
        return answer[:6000]
    except (KeyError,IndexError,TypeError,AttributeError):
        raise ValueError('模型响应格式不兼容，请检查所选模型') from None


# Audio is automatically sent on a long press. Reject an unsupported utterance
# as a whole: removing words could turn a negation into a valid command.
def _check_transcript(result):
    text = result.get('text')
    if not isinstance(text,str) or not text.strip() or len(text)>2000:
        raise ValueError('未识别到有效指令，请重试')
    text = text.strip()
    languages = result.get('languages')
    if isinstance(languages, list):
        for language in languages:
            code = language.get('code') if isinstance(language,dict) else language
            if isinstance(code,str) and code.lower().split('-')[0] not in ('zh','cmn','en','und',''):
                raise ValueError('请用中文说话，可以夹杂英文。此次语音未发送。')
    meaningful = False
    for char in unicodedata.normalize('NFKC',text):
        if char.isalpha():
            if not unicodedata.name(char,'').startswith(('CJK UNIFIED IDEOGRAPH','CJK COMPATIBILITY IDEOGRAPH','LATIN ')):
                raise ValueError('请用中文说话，可以夹杂英文。此次语音未发送。')
            meaningful = True
        elif char.isdecimal():
            meaningful = True
    if not meaningful:
        raise ValueError('未识别到有效指令，请重试')
    return {'text':text}


def _voice_form(config, audio):
    form = aiohttp.FormData()
    if config['base_url'].rstrip('/') == DEFAULTS['base_url']:
        form.add_field('model','gpt-transcribe')
        for language in ('zh','en'):
            form.add_field('languages[]',language)
    else:
        # Keep compatibility with gateways that only accept the single language field.
        form.add_field('model','gpt-4o-mini-transcribe')
        form.add_field('language','zh')
    form.add_field('prompt','以普通话为主，夹杂少量英文。中文用简体中文，英文名称、缩写和数字按原话保留。只转写实际说出的内容。结合单位区分微信步数与服务器部署。常见名称有 MyDesk、MyAgent、GitHub、Docker、VPS。')
    form.add_field('file',audio,filename='voice.m4a',content_type='audio/mp4')
    return form


async def transcribe(config, value):
    if not isinstance(value,str) or len(value)>880000:
        raise ValueError('录音过大，请缩短录音')
    try:
        audio = base64.b64decode(value, validate=True)
    except (ValueError,binascii.Error):
        raise ValueError('录音数据无效') from None
    if len(audio)>640*1024 or audio[4:8]!=b'ftyp':
        raise ValueError('请发送有效的 M4A 录音')
    result = await api(config, 'audio/transcriptions', form=_voice_form(config,audio))
    return _check_transcript(result)
