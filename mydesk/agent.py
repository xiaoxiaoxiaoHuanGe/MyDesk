"""Per-source agent enrollment, authenticated host reports and liveness."""
import hashlib
import json
import re
import secrets
from datetime import timedelta

from .config import server_sources
from .domain import instant, stamp


CODE_TTL = timedelta(minutes=10)
OFFLINE_AFTER = timedelta(minutes=3)
CLOCK_TOLERANCE = 120


class AgentError(ValueError):
    """Public protocol errors never include a supplied credential or metric."""

    def __init__(self, status=401, message='Agent 凭据无效或已过期'):
        self.status = status
        super().__init__(message)


def _digest(credential):
    if not isinstance(credential, str) or not re.fullmatch(r'[A-Za-z0-9_-]{43}', credential):
        raise AgentError()
    return hashlib.sha256(credential.encode('ascii')).digest()


def _active(spec):
    return (isinstance(spec, dict) and spec.get('provider') == 'agent'
            and spec.get('enabled', True) and bool(spec.get('agent_id')))


def _valid_metrics(metrics):
    """Only the numeric host_metrics fields may reach the dashboard."""
    def number(value, maximum, integer=False):
        return (value is None or
                ((type(value) is int or (not integer and type(value) is float)) and 0 <= value <= maximum))

    allowed = {'status', 'cpu', 'ram', 'disk', 'load', 'uptime', 'temperature', 'network'}
    if not isinstance(metrics, dict) or metrics.keys() - allowed or metrics.get('status') != 'up':
        return False
    if 'cpu' not in metrics or metrics.get('ram') is None or metrics.get('disk') is None:
        return False
    if not all(number(metrics[field], 100) for field in ('cpu', 'ram', 'disk')):
        return False
    if not number(metrics.get('uptime'), 2**63-1, integer=True) or not number(metrics.get('temperature'), 300):
        return False
    load = metrics.get('load', [None]*3)
    if not isinstance(load, list) or len(load) != 3 or not all(number(value, 10**9) for value in load):
        return False
    network = metrics.get('network', {})
    counters = {'received_bytes', 'sent_bytes'}
    rates = {'received_bytes_per_second', 'sent_bytes_per_second'}
    return (isinstance(network, dict) and not network.keys() - counters - rates
            and all(number(value, 2**64-1, integer=key in counters) for key, value in network.items()))


class AgentStore:
    def __init__(self, desk):
        self.desk = desk
        with desk.connect() as db:
            db.execute('''CREATE TABLE IF NOT EXISTS agent_sources (
                source_id TEXT PRIMARY KEY, agent_id TEXT NOT NULL,
                code_hash BLOB UNIQUE, expires_at TEXT,
                token_hash BLOB UNIQUE, enrolled_at TEXT,
                sent_at INTEGER, received_at TEXT, metrics TEXT)''')

    def issue(self, key, spec, now):
        """A new code supersedes any pending code. Active agents keep reporting until enrollment."""
        if not _active(spec):
            raise AgentError(400, '请先保存并启用 Agent 接入')
        code = secrets.token_urlsafe(32)
        expires = stamp(now + CODE_TTL)
        with self.desk.connect() as db:
            # Reusing a deleted settings key creates a new identity, without any old readings.
            db.execute('DELETE FROM agent_sources WHERE source_id=? AND agent_id<>?', (key, spec['agent_id']))
            db.execute('''INSERT INTO agent_sources (source_id,agent_id,code_hash,expires_at) VALUES (?,?,?,?)
                ON CONFLICT(source_id) DO UPDATE SET code_hash=excluded.code_hash, expires_at=excluded.expires_at''',
                       (key, spec['agent_id'], _digest(code), expires))
        return {'code': code, 'expires_at': expires}

    @staticmethod
    def _authorize(config, record):
        if record is None:
            raise AgentError()
        key = record['source_id']
        spec = server_sources(config).get(key)
        if not _active(spec) or spec['agent_id'] != record['agent_id']:
            raise AgentError()
        return key

    def enroll(self, config, code, now):
        digest = _digest(code)
        with self.desk.connect() as db:
            record = db.execute('''SELECT source_id,agent_id FROM agent_sources
                WHERE code_hash=? AND expires_at>?''', (digest, stamp(now))).fetchone()
            key = self._authorize(config, record)
            token = secrets.token_urlsafe(32)
            # Check the code again in the write so concurrent redeems cannot both succeed.
            changed = db.execute('''UPDATE agent_sources SET code_hash=NULL, expires_at=NULL,
                token_hash=?, enrolled_at=?, sent_at=NULL WHERE code_hash=?''',
                                 (_digest(token), stamp(now), digest))
            if not changed.rowcount:
                raise AgentError()
        return {'id': key, 'token': token}

    def report(self, config, token, payload, now):
        digest = _digest(token)
        received = stamp(now)
        with self.desk.connect() as db:
            record = db.execute('SELECT source_id,agent_id FROM agent_sources WHERE token_hash=?',
                                (digest,)).fetchone()
            key = self._authorize(config, record)
            if (not isinstance(payload, dict) or payload.keys() != {'timestamp', 'metrics'}
                    or type(payload['timestamp']) is not int or not _valid_metrics(payload['metrics'])):
                raise AgentError(400, 'Agent 上报格式无效')
            sent = payload['timestamp']
            if abs(sent - int(now.timestamp())) > CLOCK_TOLERANCE:
                raise AgentError(409, '请检查 Agent 系统时间')
            # Atomic across overlapping POSTs, process restarts and concurrent token rotation.
            changed = db.execute('''UPDATE agent_sources SET metrics=?, sent_at=?, received_at=?
                WHERE token_hash=? AND (sent_at IS NULL OR sent_at<?)''',
                                 (json.dumps(payload['metrics'], allow_nan=False), sent, received, digest, sent))
            if not changed.rowcount:
                raise AgentError(409, 'Agent 上报已失效或重复')
        return {'id': key, 'received_at': received}

    def rows(self, config, now):
        enabled = {key: spec for key, spec in server_sources(config).items() if _active(spec)}
        if not enabled:
            return []
        placeholders = ','.join('?' for _ in enabled)
        with self.desk.connect() as db:
            records = {r['source_id']: r for r in db.execute(
                f'''SELECT source_id,agent_id,enrolled_at,sent_at,received_at,metrics
                    FROM agent_sources WHERE source_id IN ({placeholders})''', tuple(enabled))}
        result = []
        for key, spec in enabled.items():
            row = dict(id=key, source_id=key, provider='agent', name=spec['name'], source_name=spec['name'],
                       status='unknown', cpu=None, ram=None, disk=None, updated_at=None)
            if spec.get('ip'):
                row['ip'] = spec['ip']
            record = records.get(key)
            if record and record['agent_id'] == spec['agent_id'] and record['enrolled_at']:
                if record['metrics']:
                    row.update(json.loads(record['metrics']), updated_at=record['received_at'])
                # During a rotation, show the prior sample while waiting for the new agent.
                waiting = record['sent_at'] is None
                last_seen = record['enrolled_at'] if waiting else record['received_at']
                if instant(now) - instant(last_seen) >= OFFLINE_AFTER:
                    row['status'] = 'down'
                elif waiting:
                    row['status'] = 'unknown'
            if row['status'] == 'unknown':
                row['retrying'] = True
            result.append(row)
        return result

    def row(self, key, spec, now):
        if not _active(spec):
            raise AgentError(400, '请先保存并启用 Agent 接入')
        return self.rows({'server_sources': {key: spec}}, now)[0]
