"""Text inbox with per-source authentication and transactional dispatch outbox."""
import hashlib
import hmac
import re
import secrets
from datetime import timedelta
from uuid import uuid4
from .domain import stamp,instant,text_field

ID=re.compile('[a-f0-9]{32}')
KEY=re.compile('[a-f0-9]{64}')
class IncomingError(ValueError):
    def __init__(self,status,message):self.status=status;super().__init__(message)

def parse_text(payload):
    if not isinstance(payload,dict) or payload.get('msg_type')!='text':raise IncomingError(400,'仅支持 msg_type=text')
    content=payload.get('content')
    if not isinstance(content,dict) or set(content)!={'text'} or not isinstance(content.get('text'),str) or not content['text'] or '\x00' in content['text']:
        raise IncomingError(400,'content.text 必须为非空纯文本')
    if set(payload)-{'msg_type','content','timestamp','sign'}:raise IncomingError(400,'消息结构不支持')
    if len(content['text'].encode('utf-8'))>65536:raise IncomingError(413,'请求内容过大')
    return content['text']

class Inbox:
    def __init__(self,desk):
        self.desk=desk
        with desk.connect() as db:
            db.executescript('''
                CREATE TABLE IF NOT EXISTS notification_sources(id TEXT PRIMARY KEY,name TEXT NOT NULL,
                    kind TEXT NOT NULL,enabled INTEGER NOT NULL,secret_hash TEXT NOT NULL,deleted_at TEXT,last_received_at TEXT);
                CREATE TABLE IF NOT EXISTS inbox_messages(seq INTEGER PRIMARY KEY AUTOINCREMENT,id TEXT UNIQUE NOT NULL,
                    source_id TEXT NOT NULL,source_name TEXT NOT NULL,title TEXT NOT NULL,body TEXT NOT NULL,
                    msg_type TEXT NOT NULL,received_at TEXT NOT NULL,read_at TEXT,idempotency_key TEXT,
                    UNIQUE(source_id,idempotency_key));
                CREATE INDEX IF NOT EXISTS inbox_source_seq ON inbox_messages(source_id,seq);
                CREATE TABLE IF NOT EXISTS inbox_dispatch(message_id TEXT PRIMARY KEY,created_at TEXT NOT NULL,event_id TEXT);
                CREATE TABLE IF NOT EXISTS closed_decisions(k TEXT PRIMARY KEY,closed_at TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS inbox_rate(source_id TEXT NOT NULL,received_at TEXT NOT NULL);
                CREATE INDEX IF NOT EXISTS inbox_rate_source ON inbox_rate(source_id,received_at);
            ''')
            if 'archived_at' not in {r[1] for r in db.execute('PRAGMA table_info(inbox_messages)')}:
                db.execute('ALTER TABLE inbox_messages ADD COLUMN archived_at TEXT')
            if 'restored_at' not in {r[1] for r in db.execute('PRAGMA table_info(inbox_messages)')}:
                db.execute('ALTER TABLE inbox_messages ADD COLUMN restored_at TEXT')
            db.execute('CREATE INDEX IF NOT EXISTS inbox_waiting ON inbox_messages(received_at) WHERE archived_at IS NULL')
    def sources(self):
        with self.desk.connect() as db:
            return [dict(r) for r in db.execute('SELECT id,name,kind,enabled,last_received_at FROM notification_sources WHERE deleted_at IS NULL ORDER BY rowid')]
    def create(self,data):
        name=text_field(data.get('name'),'来源名称',80);kind=data.get('kind','cpe')
        if kind not in ('cpe','text'):raise ValueError('来源类型无效')
        key=secrets.token_hex(32);identifier=uuid4().hex
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            if db.execute('SELECT COUNT(*) FROM notification_sources WHERE deleted_at IS NULL').fetchone()[0]>=50:raise ValueError('最多 50 个来源')
            db.execute('INSERT INTO notification_sources VALUES (?,?,?,1,?,NULL,NULL)',(identifier,name,kind,hashlib.sha256(key.encode()).hexdigest()))
        return {'id':identifier,'name':name,'kind':kind,'enabled':True,'receive_path':f'/api/incoming/feishu/{identifier}/{key}'}
    def change(self,identifier,data=None,action='edit',now=None):
        if not ID.fullmatch(identifier):raise ValueError('来源标识无效')
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row=db.execute('SELECT * FROM notification_sources WHERE id=? AND deleted_at IS NULL',(identifier,)).fetchone()
            if not row:raise IncomingError(404,'来源不存在')
            if action=='rotate':
                key=secrets.token_hex(32)
                db.execute('UPDATE notification_sources SET secret_hash=? WHERE id=?',(hashlib.sha256(key.encode()).hexdigest(),identifier))
                return {'receive_path':f'/api/incoming/feishu/{identifier}/{key}'}
            if action=='delete':db.execute('UPDATE notification_sources SET deleted_at=?,enabled=0 WHERE id=?',(stamp(now),identifier))
            else:
                name=text_field(data.get('name',row['name']),'来源名称',80);enabled=data.get('enabled',bool(row['enabled']))
                if type(enabled) is not bool:raise ValueError('来源开关无效')
                db.execute('UPDATE notification_sources SET name=?,enabled=? WHERE id=?',(name,enabled,identifier))
        return {'saved':True}
    def receive(self,identifier,secret,payload,key,now):
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row=db.execute('SELECT * FROM notification_sources WHERE id=? AND deleted_at IS NULL',(identifier,)).fetchone()
            if not row:raise IncomingError(404,'接收地址无效')
            if not isinstance(secret,str) or not hmac.compare_digest(hashlib.sha256(secret.encode()).hexdigest(),row['secret_hash']):raise IncomingError(401,'接收凭据无效')
            if not row['enabled']:raise IncomingError(403,'接收地址不可用')
            body=parse_text(payload)
            if (row['kind']=='cpe' and not key) or (key is not None and (not isinstance(key,str) or not KEY.fullmatch(key))):raise IncomingError(400,'Idempotency-Key 必须为 64 位小写十六进制')
            self._prune(db,now)
            if key and db.execute('SELECT 1 FROM inbox_messages WHERE source_id=? AND idempotency_key=?',(identifier,key)).fetchone():return False
            cutoff=stamp(now-timedelta(minutes=1))
            db.execute('DELETE FROM inbox_rate WHERE received_at<=?',(cutoff,))
            if db.execute('SELECT COUNT(*) FROM inbox_rate WHERE source_id=?',(identifier,)).fetchone()[0]>=60:raise IncomingError(429,'接收频率过高，请稍后重试')
            db.execute('INSERT INTO inbox_rate VALUES (?,?)',(identifier,stamp(now)))
            message=uuid4().hex;title=(body.splitlines()[0] or row['name'])[:120]
            db.execute('INSERT INTO inbox_messages(id,source_id,source_name,title,body,msg_type,received_at,idempotency_key) VALUES (?,?,?,?,?,?,?,?)',
                (message,identifier,row['name'],title,body,'text',stamp(now),key))
            db.execute('INSERT INTO inbox_dispatch VALUES (?,?,NULL)',(message,stamp(now)))
            self.desk.conditions.capture(db, 'sms' if row['kind']=='cpe' else 'inbox',
                                         identifier+':'+(key or message), [row['name'],identifier], body, now)
            db.execute('UPDATE notification_sources SET last_received_at=? WHERE id=?',(stamp(now),identifier))
            self._prune(db,now)
        return True
    def _prune(self,db,now):
        # Run with the regular server snapshot tick even when no phone is connected.
        # Moving a message back explicitly starts another 72-hour window.
        deadline=stamp(now-timedelta(hours=72))
        db.execute("""UPDATE inbox_messages SET archived_at=?, read_at=COALESCE(read_at,?)
            WHERE archived_at IS NULL AND received_at<=? AND (restored_at IS NULL OR restored_at<=?)""",
            (stamp(now),stamp(now),deadline,deadline))
        cutoff=stamp(now-timedelta(days=90))
        removed=[r[0] for r in db.execute('SELECT id FROM inbox_messages WHERE received_at<? OR seq IN (SELECT seq FROM inbox_messages ORDER BY seq DESC LIMIT -1 OFFSET 10000)',(cutoff,))]
        for identifier in removed:
            dispatch=db.execute('SELECT event_id FROM inbox_dispatch WHERE message_id=?',(identifier,)).fetchone()
            if dispatch and dispatch['event_id']:
                db.execute('DELETE FROM native_deliveries WHERE event_id=?',(dispatch['event_id'],))
                db.execute('DELETE FROM native_events WHERE id=?',(dispatch['event_id'],))
            db.execute('DELETE FROM inbox_dispatch WHERE message_id=?',(identifier,));db.execute('DELETE FROM inbox_messages WHERE id=?',(identifier,))
    def page(self,limit=50,before=None,source_id=None,now=None,archived=False,*,page=None,anchor=None):
        """Keep the previous cursor API. Numbered pages use a stable arrival boundary."""
        if type(archived) is not bool:raise ValueError('归档筛选无效')
        if (type(limit) is not int or not 1<=limit<=100
                or source_id is not None and (not isinstance(source_id,str) or not ID.fullmatch(source_id))
                or before is not None and (page is not None or type(before) is not int or not 1<=before<2**63)
                or page is not None and (type(page) is not int or page<1)
                or anchor is not None and (type(anchor) is not int or not 0<=anchor<2**63)):
            raise ValueError('分页参数无效')
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE' if now else 'BEGIN')
            if now:self._prune(db,now)
            latest=db.execute('SELECT COALESCE(MAX(seq),0) FROM inbox_messages').fetchone()[0]
            if anchor is None:anchor=latest
            scope=(anchor,source_id,source_id)
            counts=dict(db.execute("""SELECT archived_at IS NOT NULL,COUNT(*) FROM inbox_messages
                WHERE seq<=? AND (? IS NULL OR source_id=?) GROUP BY archived_at IS NOT NULL""",scope))
            total=counts.get(int(archived),0)
            pages=max(1,(total+limit-1)//limit)
            number=min(page or 1,pages)
            rows=[dict(r) for r in db.execute("""SELECT seq,id,source_id,source_name,title,body,
                msg_type,received_at,read_at,archived_at FROM inbox_messages
                WHERE seq<=? AND (? IS NULL OR source_id=?) AND (archived_at IS NOT NULL)=?
                  AND (? IS NULL OR seq<?) ORDER BY seq DESC LIMIT ? OFFSET ?""",
                (*scope,archived,before,before,limit+1,(number-1)*limit))]
        for row in rows:row['summary']=row['body'][:500]
        return dict(items=rows[:limit],next_cursor=rows[limit-1]['seq'] if len(rows)>limit else None,
                    page=number,pages=pages,total=total,inbox_count=counts.get(0,0),archive_count=counts.get(1,0),
                    anchor=anchor,latest_seq=latest)

    def detail(self,identifier):
        with self.desk.connect() as db:row=db.execute('SELECT * FROM inbox_messages WHERE id=?',(identifier,)).fetchone()
        if not row:raise IncomingError(404,'消息已清理或不存在')
        result=dict(row);result.pop('idempotency_key',None);return result
    def read(self,data,now):
        ids=data.get('ids');through=data.get('through_seq')
        if ids is not None and through is not None:raise ValueError('已读范围无效')
        with self.desk.connect() as db:
            if ids is not None:
                if not isinstance(ids,list) or len(ids)>100 or any(not isinstance(i,str) or not ID.fullmatch(i) for i in ids):raise ValueError('消息标识无效')
                for i in ids:db.execute('UPDATE inbox_messages SET read_at=COALESCE(read_at,?) WHERE id=?',(stamp(now),i))
            elif type(through) is int and through>=0:
                db.execute('UPDATE inbox_messages SET read_at=COALESCE(read_at,?) WHERE seq<=?',(stamp(now),through))
            else:raise ValueError('已读范围无效')
        return {'saved':True}
    def archive(self,data,now):
        ids=data.get('ids');archived=data.get('archived')
        if type(archived) is not bool or not isinstance(ids,list) or not 1<=len(ids)<=100 or any(not isinstance(i,str) or not ID.fullmatch(i) for i in ids):raise ValueError('归档范围无效')
        with self.desk.connect() as db:
            for identifier in ids:
                db.execute("""UPDATE inbox_messages SET archived_at=?,read_at=COALESCE(read_at,?),
                            restored_at=? WHERE id=? AND (archived_at IS NOT NULL)!=?""",
                           (stamp(now) if archived else None,stamp(now),None if archived else stamp(now),identifier,archived))
        return {'saved':True}
    def settle(self,keys,now):
        if not isinstance(keys,list) or len(keys)>100 or not all(isinstance(k,str) and re.fullmatch('[a-f0-9]{64}',k) for k in keys):
            raise ValueError('审批归档标识无效')
        changed=0
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            for k in keys:
                if not db.execute('INSERT OR IGNORE INTO closed_decisions VALUES (?,?)',(k,stamp(now))).rowcount:continue
                changed+=db.execute("UPDATE inbox_messages SET archived_at=?,read_at=COALESCE(read_at,?) WHERE source_id='00000000000000000000000000000001' AND idempotency_key=? AND archived_at IS NULL",(stamp(now),stamp(now),k)).rowcount
            db.execute("DELETE FROM closed_decisions WHERE closed_at<?",(stamp(now-timedelta(days=100)),))
        return changed

    def snapshot(self,now):
        with self.desk.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            self._prune(db,now)
            archived=[r[0] for r in db.execute("SELECT id FROM inbox_messages WHERE archived_at IS NOT NULL ORDER BY archived_at DESC LIMIT 256")]
            recent=[dict(r) for r in db.execute('SELECT seq,id,source_id,source_name,title,received_at,read_at,archived_at,substr(body,1,500) AS summary FROM inbox_messages WHERE archived_at IS NULL ORDER BY seq DESC LIMIT 3')]
            inbox_count,archive_count,unread=db.execute("""SELECT COUNT(*)-COUNT(archived_at),COUNT(archived_at),
                     COUNT(CASE WHEN read_at IS NULL AND archived_at IS NULL THEN 1 END) FROM inbox_messages""").fetchone()
            latest=db.execute('SELECT COALESCE(MAX(seq),0) FROM inbox_messages').fetchone()[0]
            sources=[dict(r) for r in db.execute('SELECT id,name,kind,enabled,last_received_at FROM notification_sources WHERE deleted_at IS NULL ORDER BY rowid')]
        return {'inbox_count':inbox_count,'archive_count':archive_count,'archived_ids':archived,'archive_supported':True,'supported':True,'recent':recent,'unread':unread,'latest_seq':latest,'sources':sources}
