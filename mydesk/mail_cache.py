"""Small, encrypted, mail-only cache. Never include body text in the dashboard snapshot."""
import hashlib
import json
import os
from pathlib import Path
from threading import Lock
from datetime import timedelta
from cryptography.fernet import Fernet, InvalidToken

RETENTION = timedelta(days=7)
_KEY_LOCK = Lock()


class BodyCache:
    def __init__(self, desk):
        self.desk = desk
        self.key_file = Path(desk.path + '.mail-key')
        self.cipher = None
        with desk.connect() as db:
            db.execute('''CREATE TABLE IF NOT EXISTS mail_previews(
                address TEXT PRIMARY KEY, account TEXT NOT NULL,
                cached_at INTEGER NOT NULL, encrypted BLOB NOT NULL)''')
            db.execute('CREATE INDEX IF NOT EXISTS preview_expiry ON mail_previews(cached_at)')

    def _fernet(self):
        with _KEY_LOCK:
            if self.cipher is None:
                if not self.key_file.exists():
                    try:
                        fd = os.open(self.key_file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                        with os.fdopen(fd, 'wb') as f:
                            f.write(Fernet.generate_key())
                    except FileExistsError:
                        pass
                self.cipher = Fernet(self.key_file.read_bytes())
            return self.cipher

    @staticmethod
    def scope(account, spec):
        fields = (account, spec.get('host','imap.gmail.com'), spec['username'], spec.get('mailbox','INBOX'))
        return hashlib.sha256(json.dumps(fields).encode()).hexdigest()

    @staticmethod
    def key(scope, validity, uid):
        return hashlib.sha256(json.dumps([scope, str(validity), str(uid)]).encode()).hexdigest()

    def read(self, key, now):
        with self.desk.connect() as db:
            row = db.execute('SELECT encrypted FROM mail_previews WHERE address=? AND cached_at>?',
                             (key, int((now-RETENTION).timestamp()))).fetchone()
        if row:
            try:
                obj = json.loads(self._fernet().decrypt(row[0]))
                if obj.pop('key', '') == key and isinstance(obj.get('body'),str):
                    return obj
            except (InvalidToken, ValueError, OSError):
                pass
        return None

    def put(self, scope, key, body, now):
        try:
            raw = json.dumps(dict(key=key, body=body['body'][:40000],
                                  truncated=bool(body.get('truncated'))),ensure_ascii=False).encode()
            encrypted = self._fernet().encrypt(raw)
        except (OSError, ValueError):
            return
        with self.desk.connect() as db:
            db.execute('INSERT OR REPLACE INTO mail_previews VALUES (?,?,?,?)',
                       (key, scope, int(now.timestamp()), encrypted))

    def prune(self, accounts, now):
        scopes = [self.scope(k,s) for k,s in accounts.items() if s.get('enabled',True)]
        with self.desk.connect() as db:
            db.execute('DELETE FROM mail_previews WHERE cached_at<=? OR account NOT IN ('+
                       ','.join('?' for _ in scopes)+')', (int((now-RETENTION).timestamp()),*scopes))
            db.execute('DELETE FROM mail_previews WHERE address IN (SELECT address FROM mail_previews '
                       'ORDER BY cached_at DESC LIMIT -1 OFFSET 500)')
