"""Public updates for one turn. Only agentMessage text and application labels,
never internal reasoning events, tool arguments, raw I/O or approval proofs.
"""
import re
import time


def screen_context(source):
    """Hints about the active view cannot authorize actions."""
    if not isinstance(source, dict):
        return {}
    page = source.get('page')
    if page not in ('server', 'servers', 'task', 'tasks', 'network', 'ip', 'delta', 'reminders', 'steps'):
        return {}
    result = {'page': page}
    for key in ('host', 'task', 'id', 'metric', 'status', 'sampled_at'):
        value = source.get(key)
        if isinstance(value, str) and re.fullmatch(r'[\w .:+/()\-·（）]{1,85}', value):
            result[key] = safe_public(value)
    for key in ('cpu', 'ram', 'disk'):
        value = source.get(key)
        if type(value) in (int, float) and 0 <= value <= 100:
            result[key] = value
    return result


def safe_public(text):
    if not isinstance(text, str):
        return ''
    if '以下为完整 Bash 程序' in text:
        return '操作内容已收起，请以审批卡为准。'
    text = re.sub(r'(?is)\x60{3}.*?(?:\x60{3}|\Z)', '〔代码已收起〕', text[:18000])
    text = re.sub(r'(?i)(?:data:\S+;base64,|Bearer\s+|sk-(?:proj-)?|ghp_|github_pat_|/hook/)[a-z0-9_./+=-]+',
                  '[已隐藏]', text)
    return re.sub(r'(?im)(?:cookie|authorization|password|api[_-]?key|secret[_-]?key|密码|验证码)\s*[:=：][^\n]*',
                  '[已隐藏]', text)


class PublicTimeline:
    """One changing public draft, immutable completed notes and keyed tool states."""
    def __init__(self, data):
        self.data = data
        self.rows = data['timeline'] = []
        self.started = time.monotonic()
        self.last_save = 0.
        self.checkpoint = None
        self.draft = ''
        self.item = None
        self.used = 0
        self.pending = {}

    def _save(self, force=False):
        self.data['last_progress_at'] = int(time.time())
        now = time.monotonic()
        if self.checkpoint and (force or now - self.last_save >= 1.5):
            self.last_save = now
            self.checkpoint()

    def _append(self, kind, text, status):
        if len(self.rows) >= 768:
            self.data['timeline_limited'] = True
            return
        row = dict(seq=len(self.rows)+1, kind=kind, text=text, status=status,
                   ms=round((time.monotonic()-self.started)*1000))
        self.rows.append(row)
        return row

    def seal(self):
        text = self.draft.strip()
        self.item, self.draft = None, ''
        self.data.pop('draft_seq', None)
        if not text:
            return
        note = safe_public(text)
        if self.used + len(note) > 90000:
            self.data['timeline_limited'] = True
            note = note[:max(0, 90000-self.used)]
        if note:
            self._append('note', note, 'done')
            self.used += len(note)

    def message(self, key, text, completed=False, commentary=False):
        if not isinstance(text, str) or not text.strip():
            return
        if self.item is not None and self.item != key:
            self.seal()
        self.item = key
        self.draft = text[:18000]
        self.data.update(progress='正在回复', reply=safe_public(self.draft), draft_seq=len(self.rows)+1)
        if completed and commentary:
            self.seal()
            self.data['reply'] = ''
        self._save(force=completed)

    def __call__(self, phase, text):
        if text:
            if self.draft and not text.startswith(self.draft):
                self.seal()
            self.message('stream', text)
            self.data['progress'] = phase
        else:
            changed = bool(self.draft)
            self.seal()
            if self.data.get('state') != 'approval':
                self.data.update(progress=phase, reply='')
            if changed:
                self._save(True)

    def start(self, key, label):
        if key in self.pending:
            return
        self.seal()
        label = safe_public(label)[:120] or '调用工具'
        row = self._append('tool', label, 'running')
        if row:
            self.pending[key] = row
        self.data.update(progress=label, reply='')
        self._save(True)

    def end(self, key, success):
        row = self.pending.pop(key, None)
        if row:
            row['status'] = 'done' if success else 'failed'
            row['duration_ms'] = max(0, round((time.monotonic()-self.started)*1000)-row['ms'])
            if self.data.get('progress') == row['text'] and self.data.get('state') == 'running':
                self.data['progress'] = '正在核对结果'
            self._save(True)

    def finish(self, state, answer):
        self.checkpoint = None
        if state == 'done' and self.draft.strip() == (answer or '').strip():
            self.draft = ''
        self.seal()
        for row in self.pending.values():
            row['status'] = 'stopped' if state == 'cancelled' else 'failed'
        self.pending.clear()
