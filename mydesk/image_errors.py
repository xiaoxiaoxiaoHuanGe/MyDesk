"""Image API failures safe to store in conversation history. Never echo provider text."""
import asyncio
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
import json
import re

import aiohttp


class ImageIssue(ValueError):
    def __init__(self, message, evidence):
        super().__init__(message)
        self.evidence = evidence


_CATEGORIES = {
    'violence': '暴力', 'violence/graphic': '血腥暴力', 'sexual': '色情内容',
    'sexual/minors': '涉及未成年人的性内容', 'harassment': '骚扰',
    'harassment/threatening': '骚扰或威胁', 'hate': '仇恨', 'hate/threatening': '仇恨或威胁',
    'self-harm': '自残', 'self-harm/intent': '自残意图', 'self-harm/instructions': '自残指导',
    'illicit': '违法活动', 'illicit/violent': '暴力违法活动',
}
_FIELDS = {
    'model': '图片模型', 'size': '尺寸', 'quality': '画质', 'n': '生成张数',
    'image': '参考图', 'image[]': '参考图', 'image[0]': '参考图', 'mask': '蒙版',
    'prompt': '图片描述', 'output_format': '输出格式', 'background': '背景选项',
    'input_fidelity': '参考图保真度', 'moderation': '审核设置',
}
_POLICY_CODES = {'moderation_blocked', 'content_policy_violation', 'safety_violation',
                 'image_generation_user_error_content_policy_violation', 'content_filter'}
_QUOTA = {'billing_hard_limit_reached', 'insufficient_quota', 'billing_not_active', 'usage_limit_reached'}
_CODES = _POLICY_CODES | _QUOTA | {
    'invalid_prompt', 'invalid_image', 'invalid_image_format', 'invalid_image_url',
    'image_too_large', 'invalid_value', 'invalid_size', 'invalid_request_error', 'invalid_api_key',
    'model_not_found', 'unsupported_value', 'unsupported_parameter', 'invalid_parameter',
    'missing_required_parameter', 'rate_limit_exceeded', 'permission_denied',
    'server_error', 'server_is_overloaded', 'invalid_model', 'image_generation_failed',
    'authentication_error', 'rate_limit_error', 'tokens', 'requests', 'bad_request',
}
_POLICY_MESSAGE = re.compile(
    r'(?:blocked|rejected|flagged) by (?:our |the )?(?:safety system|moderation system|safety filter)'
    r'|(?:violate[s]?|does not comply with) (?:our |the )?content polic(?:y|ies)'
    r'|content_policy_violation|moderation_blocked|did not meet safety requirements', re.I)


def retry_seconds(header):
    try:
        if header.isdigit():
            return int(header) if len(header)<=8 else 0
        delay = parsedate_to_datetime(header) - datetime.now(timezone.utc)
        return max(0, int(delay.total_seconds()) + 1)
    except (AttributeError, TypeError, ValueError, OverflowError):
        return 0


def request_id(headers):
    value = headers.get('x-request-id', '') or headers.get('X-Request-Id', '')
    return value if re.fullmatch(r'(?:req[_-])?[a-fA-F0-9-]{8,80}', value) else ''


async def image_http_error(response):
    """Read a small JSON envelope only. Bad/slow/error HTML still gets an HTTP receipt."""
    status = response.status
    parts = [f'图片接口 HTTP {status}']
    rid = request_id(response.headers)
    if rid:
        parts.append('请求编号 '+rid)
    error = {}
    try:
        async with asyncio.timeout(3):
            buf = bytearray()
            async for chunk in response.content.iter_chunked(4096):
                if len(buf) + len(chunk) > 32768:
                    break
                buf.extend(chunk)
            else:
                payload = json.loads(buf)
                if isinstance(payload, dict) and isinstance(payload.get('error'), dict):
                    error = payload['error']
    except (ValueError, RecursionError, TimeoutError, OSError, aiohttp.ClientError):
        pass
    code, kind, field = (error.get(k) if isinstance(error.get(k),str) else ''
                         for k in ('code','type','param'))
    for key, value in [('code',code), ('type',kind), ('param',field)]:
        if value in (_FIELDS if key=='param' else _CODES):
            parts.append(key+'='+value)
    message = error.get('message')
    policy = (code in _POLICY_CODES or kind in _POLICY_CODES or
              (status in (400,403,422) and code in ('','invalid_prompt','invalid_request_error','image_generation_failed')
               and isinstance(message,str) and _POLICY_MESSAGE.search(message)))
    if policy:
        details = error.get('moderation_details')
        details = details if isinstance(details,dict) else {}
        stage = details.get('moderation_stage')
        label = '输入内容' if stage=='input' else '生成结果' if stage=='output' else '本次图片请求'
        categories = details.get('categories')
        categories = categories if isinstance(categories,list) else []
        names = list(dict.fromkeys(_CATEGORIES[c] for c in categories if isinstance(c,str) and c in _CATEGORIES))
        reason = '涉及'+'、'.join(names)+'。' if names else '接口未提供具体拦截原因。'
        parts.append(label+'未通过审核')
        msg = label+'未通过 OpenAI 安全审核，'+reason
    elif code in _QUOTA or kind in _QUOTA:
        msg = '图片接口的额度或账单受限，请检查项目预算和余额。'
    elif status==429:
        wait = retry_seconds(response.headers.get('Retry-After',''))
        msg = '图片请求过于频繁。'+(f'请等待 {wait} 秒后再试。' if wait else '请稍后再试。')
    elif status==401:
        msg = '图片接口鉴权失败，请检查 OpenAI 密钥。'
    elif status==403:
        msg = '图片接口拒绝访问，请核对项目和模型权限。'
    elif status==404 or code in ('model_not_found','invalid_model'):
        msg = '图片接口或模型不可用，请核对模型名称和访问权限。'
    elif status==413 or code=='image_too_large':
        msg = '参考图过大，请减小图片后再试。'
    elif status in (400,422):
        if code=='invalid_prompt' and not field: field='prompt'
        if code=='invalid_size' and not field: field='size'
        if code in ('invalid_image','invalid_image_format','invalid_image_url') and not field: field='image'
        if field in _FIELDS:
            msg = f'图片接口不接受当前{_FIELDS[field]}，请检查后再试。'
        else:
            msg = f'图片请求被拒绝（HTTP {status}），未能确认具体原因。'
    else:
        msg = f'图片接口返回 HTTP {status}，无法确认是否已生成。'
    if not policy:
        msg += '未自动重试。'
    return ImageIssue(msg,' · '.join(parts))
