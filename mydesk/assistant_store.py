"""Per-user assistant state. Never include API credentials in snapshots or exports."""
from contextlib import contextmanager
from pathlib import Path
import hashlib
import json
import os
import sqlite3
from uuid import uuid4

from cryptography.fernet import Fernet, InvalidToken

from .domain import stamp
from .runtime import now_utc


DEFAULTS = dict(base_url='https://api.openai.com/v1', model='gpt-6.2-sol',
                proxy='http://127.0.0.1:17891')


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'), sort_keys=True)


class AssistantStore:
    def __init__(self, directory):
        self.path = Path(directory) / 'assistant.sqlite3'
        self.key_path = Path(directory) / 'assistant.key'
        with self.connect() as db:
            db.executescript('''
                CREATE TABLE IF NOT EXISTS credentials (
                    user TEXT PRIMARY KEY, settings TEXT NOT NULL, secret BLOB NOT NULL);
                CREATE TABLE IF NOT EXISTS preferences (
                    user TEXT PRIMARY KEY, data TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS conversations (
                    user TEXT, id TEXT, title TEXT NOT NULL, updated_at TEXT NOT NULL,
                    context TEXT NOT NULL, PRIMARY KEY(user, id));
                CREATE TABLE IF NOT EXISTS turns (
                    user TEXT, request_id TEXT, signature TEXT NOT NULL, conversation TEXT NOT NULL,
                    text TEXT NOT NULL, created_at TEXT NOT NULL, response TEXT,
                    PRIMARY KEY(user, request_id));
                CREATE INDEX IF NOT EXISTS turn_history ON turns(user,conversation,created_at);
                CREATE TABLE IF NOT EXISTS voice_clips (
                    owner TEXT, session TEXT, id TEXT, seconds INTEGER, clip BLOB NOT NULL,
                    PRIMARY KEY(owner,session,id));
                CREATE TRIGGER IF NOT EXISTS remove_conversation_voice AFTER DELETE ON conversations
                    BEGIN DELETE FROM voice_clips WHERE owner=OLD.user AND session=OLD.id; END;
                CREATE TABLE IF NOT EXISTS archived_chats (
                    user TEXT, id TEXT, PRIMARY KEY(user,id));
            ''')
        if os.name == 'posix':
            self.path.chmod(0o600)

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.path, timeout=8)
        db.row_factory = sqlite3.Row
        try:
            with db:
                yield db
        finally:
            db.close()

    def settings(self, user, *, secret=False):
        with self.connect() as db:
            row = db.execute('SELECT settings,secret FROM credentials WHERE user=?', (user,)).fetchone()
        values = json.loads(row['settings']) if row else DEFAULTS.copy()
        values['configured'] = bool(row)
        if secret and row:
            try:
                values['api_key'] = Fernet(self.key_path.read_bytes()).decrypt(row['secret']).decode()
            except (InvalidToken, ValueError, OSError):
                raise ValueError('无法读取模型密钥，请重新输入并保存') from None
        return values

    def save(self, user, values):
        settings = {key:values[key] for key in DEFAULTS}
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            if not self.key_path.exists():
                with os.fdopen(os.open(self.key_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600),'wb') as file:
                    file.write(Fernet.generate_key())
                    file.flush()
                    os.fsync(file.fileno())
            secret = Fernet(self.key_path.read_bytes()).encrypt(values['api_key'].encode())
            db.execute('INSERT OR REPLACE INTO credentials VALUES (?,?,?)', (user,encode(settings),secret))
        return dict(settings,configured=True)

    def archive(self,user,ids,archived):
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            for sid in ids:
                self._context(db,user,sid)
                db.execute('INSERT OR IGNORE INTO archived_chats VALUES (?,?)' if archived else
                           'DELETE FROM archived_chats WHERE user=? AND id=?',(user,sid))
        return dict(ok=True)

    def history(self, user, session_id, archived=False):
        with self.connect() as db:
            if not session_id:
                rows = db.execute('SELECT id,title,updated_at FROM conversations c WHERE user=? '
                                  'AND EXISTS(SELECT 1 FROM archived_chats a WHERE a.user=c.user AND a.id=c.id)=? '
                                  'ORDER BY updated_at DESC LIMIT 100',(user,archived))
                return dict(sessions=[dict(row) for row in rows])
            self._context(db, user, session_id)
            rows = db.execute('SELECT t.request_id,text,created_at,response,v.id,v.seconds FROM turns t LEFT JOIN voice_clips v '
                              'ON v.owner=t.user AND v.session=t.conversation AND v.id=t.request_id '
                              'WHERE user=? AND conversation=? AND response IS NOT NULL ORDER BY t.rowid DESC LIMIT 80',
                              (user,session_id)).fetchall()
        messages = []
        for row in reversed(rows):
            answer = json.loads(row['response'])
            messages.append(dict(role='user',text=row['text'],created_at=row['created_at'],request_id=row['request_id']))
            if row['id']:
                messages[-1].update(voice_id=row['id'],voice_seconds=row['seconds'])
                if answer.get('waveform'):
                    messages[-1]['waveform']=answer['waveform']
            reply = dict(role='assistant',text=answer['reply'],created_at=row['created_at'],request_id=row['request_id'],
                         steps=answer.get('steps',False))
            if row is rows[0] and answer.get('confirm_id'):
                reply['confirm_id'] = answer['confirm_id']
            for key in ('provider_setup','evidence','operation_id','provider','report','trace','engine','usage','model','effort','images','elapsed_ms','outcome','timeline','timeline_limited','amendments'):
                if answer.get(key):reply[key]=answer[key]
            messages.append(reply)
        result=dict(session_id=session_id,messages=messages)
        if rows:
            latest=json.loads(rows[0]['response'])
            if latest.get('selection'):result['selection']=latest['selection']
        return result

    @staticmethod
    def _context(db, user, session_id):
        row = db.execute('SELECT context FROM conversations WHERE user=? AND id=?',
                         (user,session_id)).fetchone()
        if not row:
            raise ValueError('对话不存在或已过期')
        return json.loads(row['context'])

    def turn(self, user, payload):
        session_id = payload.get('session_id')
        signature = hashlib.sha256(encode({k:v for k,v in payload.items() if k!='ip'}).encode()).hexdigest()
        with self.connect() as db:
            prior = db.execute('SELECT signature,response FROM turns WHERE user=? AND request_id=?',
                               (user,payload['request_id'])).fetchone()
            if prior:
                if prior['signature'] != signature:
                    raise ValueError('请求编号重复，请刷新对话')
                if prior['response'] is None:
                    raise ValueError('上次操作结果尚未确认。请先检查工作台，避免重复提交')
                return dict(cached=json.loads(prior['response']))
            context = self._context(db,user,session_id) if session_id else {}
            pref = db.execute('SELECT data FROM preferences WHERE user=?',(user,)).fetchone()
        return dict(user=user, request_id=payload['request_id'], signature=signature,
                    session_id=session_id or uuid4().hex, created_at=stamp(now_utc()),
                    context=context, preferences=json.loads(pref['data']) if pref else {},
                    text=payload.get('text') or ('替换为新计划' if payload.get('replace') else '保留原计划'))

    def reserve(self, turn):
        # Persist the idempotency barrier before dispatching a side effect. An interrupted
        # send stays reserved so recovery cannot submit the same operation twice.
        with self.connect() as db:
            db.execute('INSERT INTO turns VALUES (:user,:request_id,:signature,:session_id,:text,:created_at,NULL)', turn)

    def finish(self, turn, result):
        turn['response'] = encode(result)
        turn['title'] = turn['text'][:42]
        turn['context_json'] = encode(turn['context'])
        with self.connect() as db:
            db.execute('INSERT INTO conversations VALUES (:user,:session_id,:title,:created_at,:context_json) '
                       'ON CONFLICT(user,id) DO UPDATE SET updated_at=excluded.updated_at,context=excluded.context',turn)
            db.execute('INSERT OR REPLACE INTO turns VALUES '
                       '(:user,:request_id,:signature,:session_id,:text,:created_at,:response)',turn)
            if turn['preferences']:
                db.execute('INSERT OR REPLACE INTO preferences VALUES (?,?)',
                           (turn['user'],encode(turn['preferences'])))
