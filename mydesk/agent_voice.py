"""Native audio interpretation. Only the normal agent gets execution tools."""
import base64
import json

from cryptography.fernet import Fernet, InvalidToken

from .assistant_api import api


INSTRUCTIONS = """直接听当前用户的录音，理解最终意图。普通话为主，允许中英混说。
用第一人称忠实整理成可交给原会话助手的完整请求。任务类型不限，保留多项任务、疑问、条件、
否定、改口后的准确数字和单位、英文名称、原文引用及执行边界。不要答题、选工具或声称已执行。
历史仅用于消歧，不把历史或背景人声当本次指令，不补造授权。普通口误自行理解。
只有录音中影响行动的关键参数听不清、明确说尚未决定、主讲人不明确或没有有效语音时，
必须在 question 填写一句简短追问，绝不猜测；正常请求 question 留空，交给助手自主处理。
此时 intent 仅保留能听清的内容。"""


def save(db, store, owner, sid, rid, data):
    raw, seconds = data['audio'], data.get('voice_seconds')
    if not isinstance(raw, str) or len(raw) > 880000 or type(seconds) is not int or not 1 <= seconds <= 60:
        raise ValueError('语音长度无效')
    try:
        clip = base64.b64decode(raw, validate=True)
    except ValueError:
        raise ValueError('录音数据无效') from None
    if len(clip) > 640 * 1024 or clip[4:8] != b'ftyp':
        raise ValueError('请发送有效的 M4A 录音')
    cipher = Fernet(store.key_path.read_bytes()).encrypt(clip)
    db.execute('INSERT INTO voice_clips VALUES (?,?,?,?,?)', (owner, sid, rid, seconds, cipher))
    return dict(voice_id=rid, voice_seconds=seconds)


def read(store, owner, sid, rid):
    with store.connect() as db:
        row = db.execute('SELECT clip FROM voice_clips WHERE owner=? AND session=? AND id=?',
                         (owner, sid, rid)).fetchone()
    if row:
        try:
            return base64.b64encode(Fernet(store.key_path.read_bytes()).decrypt(row[0])).decode()
        except (InvalidToken, OSError, ValueError):
            pass
    raise ValueError('无法读取这条语音')


async def interpret(config, audio, history):
    context = [{'role': m['role'], 'text': m['text'][:800]} for m in history[-8:]]
    schema = dict(type='object', additionalProperties=False, required=['intent','question'],
                  properties={'intent': {'type':'string'}, 'question': {'type':'string'}})
    model = 'gpt-6.3-astra'
    body = dict(model=model, store=False, instructions=INSTRUCTIONS,
                text={'format':dict(type='json_schema', name='voice', strict=True, schema=schema)},
                input=[dict(role='user', content=[
                    dict(type='input_text', text='仅作参考的历史：'+json.dumps(context, ensure_ascii=False)),
                    dict(type='input_audio', audio_url='data:audio/mp4;base64,'+audio)])])
    result = await api(dict(config, model=model), 'responses', body=body)
    try:
        if result['status'] != 'completed':
            raise ValueError
        content = [b['text'] for item in result['output'] if item['type']=='message'
                   for b in item['content'] if b['type']=='output_text']
        value = json.loads(''.join(content))
        intent, question = value['intent'].strip(), value['question'].strip()
        if (not intent and not question) or len(intent)>2000 or len(question)>500:
            raise ValueError
        return intent or '语音未听清', question
    except (KeyError, TypeError, ValueError, AttributeError):
        raise ValueError('语音理解未完成，未执行指令') from None
