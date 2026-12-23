"""MyAgent networkless inventory collector.

Only the collector reads Docker, journal, backup metadata or recovery policy.
No raw log, process argument, filesystem path or endpoint goes into a report.
"""

from collections import Counter
import json
import os
from pathlib import Path
import re
import selectors
import stat
import subprocess
import tempfile
import time


INVENTORY = Path('/etc/myagent/inventory.json')
SNAPSHOT = Path('/run/myagent-inventory/snapshot.json')
REQUESTS = Path('/var/lib/myagent-node/requests.json')
HISTORY = Path('/var/lib/myagent-inventory/history.json')

NAME = re.compile(r'(?!(?:.*)(?:secret|password|token|bearer|cookie|api[_-]?key|[a-f0-9]{32}))'
                  r'[A-Za-z0-9][A-Za-z0-9_.-]{0,79}', re.ASCII | re.I)
ERRORS = {
    'oom': r'out of memory|oom.?kill',
    'storage': r'no space left|disk full|read-only file system',
    'timeout': r'time.?out|timed out',
    'refused': r'connection refused',
    'permission': r'permission denied|unauthorized|access denied',
    'tls': r'certificate.*(?:expired|failed|invalid)|tls handshake error',
    'other': r'\b(?:error|critical|fatal|failed|panic|exception)\b',
}


def run(*args, stderr=False, timeout=5, limit=256 * 1024):
    """Bound both wall time and bytes, including a single oversized log line."""
    env = {'PATH': '/usr/local/bin:/usr/bin:/bin', 'LC_ALL': 'C', 'HOME': '/nonexistent'}
    try:
        with subprocess.Popen(args, stdout=subprocess.PIPE, stdin=subprocess.DEVNULL, env=env,
                              stderr=subprocess.STDOUT if stderr else subprocess.DEVNULL) as child:
            end = time.monotonic() + timeout
            data = bytearray()
            try:
                with selectors.DefaultSelector() as selector:
                    selector.register(child.stdout, selectors.EVENT_READ)
                    while selector.select(end - time.monotonic()):
                        block = os.read(child.stdout.fileno(), 16384)
                        if not block:
                            if child.wait(timeout=end - time.monotonic()) == 0:
                                return data.decode('utf-8', 'replace')
                            return None
                        data.extend(block)
                        if len(data) > limit or time.monotonic() >= end:
                            return None
            finally:
                if child.poll() is None:
                    child.kill()
    except (OSError, subprocess.TimeoutExpired):
        pass
    return None


def error_counts(text):
    counts = Counter()
    for line in text.splitlines():
        for category, pattern in ERRORS.items():
            if re.search(pattern, line, re.I):
                counts[category] += 1
                break
    return dict(counts)


def log_counts(kind, name, allowed):
    if not NAME.fullmatch(name) or name not in allowed:
        return None
    if kind == 'docker':
        text = run('docker', 'logs', '--since', '5m', '--tail', '100', name, stderr=True)
    elif kind == 'systemd' and name.endswith('.service'):
        text = run('journalctl', '--no-pager', '--since', '5 minutes ago', '-n', '100',
                   '-o', 'cat', '-u', name)
    else:
        return None
    return error_counts(text) if text is not None else None


def backup(config, now):
    """Newest file's metadata, including empty/overdue failures. No restore claim."""
    root, pattern = Path(config['path']), config.get('glob', '*')
    if not root.is_absolute() or root.is_symlink() or '/' in pattern or '\\' in pattern:
        return {'ok': False}
    try:
        latest = max((path.stat() for path in root.glob(pattern)
                      if not path.is_symlink() and path.is_file()), key=lambda s: s.st_mtime)
    except (OSError, ValueError):
        return {'ok': False}
    age = now - int(latest.st_mtime)
    return dict(age=age, size=latest.st_size,
                ok=latest.st_size > 0 and 0 <= age <= config.get('max_age', 90000))


def version(tag):
    if re.search(r'secret|password|token|bearer|cookie|api[_-]?key|[a-f0-9]{32}', tag, re.I):
        return None
    return tag if re.fullmatch(r'(?:latest|stable|v?\d[0-9A-Za-z.+_~-]{0,39})', tag) else None


def containers(config):
    names = run('docker', 'ps', '-a', '--format', '{{.Names}}')
    if names is None:
        raise OSError
    names = [s for s in names.splitlines() if NAME.fullmatch(s)][:120]
    if not names:
        return []
    details = run('docker', 'inspect', '--type=container', '--format',
                  '{{.Name}}\t{{.State.Status}}\t{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}'
                  '\t{{.RestartCount}}\t{{.Config.Image}}', *names)
    if details is None:
        raise OSError
    stats = run('docker', 'stats', '--no-stream', '--format', '{{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}')
    resources = {}
    for line in (stats or '').splitlines():
        fields = line.split('\t')
        if len(fields) != 3:
            continue
        name, cpu, mem = fields
        match = re.match(r'(\d+(?:\.\d+)?)\s*([KMGT]?)i?B', mem)
        if match and re.fullmatch(r'\d+(?:\.\d+)?%', cpu):
            amount = int(float(match[1]) * 1024 ** (' KMGT'.index(match[2] or ' ')))
            resources[name] = dict(cpu=float(cpu[:-1]), memory_bytes=amount)
    result = []
    for line in details.splitlines():
        fields = line.split('\t')
        if len(fields) != 5:
            continue
        name, state, health, restarts, image = fields
        name = name.lstrip('/')
        if name not in names or state not in ('running', 'created', 'restarting', 'paused', 'exited', 'dead', 'removing'):
            continue
        health = health if health in ('starting', 'healthy', 'unhealthy', 'none') else 'unknown'
        status = 'up' if state == 'running' and health in ('healthy', 'none') else 'unknown'
        if health == 'unhealthy' or state in ('dead', 'restarting'):
            status = 'down'
        result.append(dict(name=name, kind='docker', state=state, status=status, health=health,
                           restarts=int(restarts), version=version(image.split('/')[-1].partition(':')[2]),
                           errors=log_counts('docker', name, config.get('docker_logs', [])),
                           **resources.get(name, {})))
    return result


def units(config):
    listing = run('systemctl', 'list-units', '--type=service,timer', '--no-legend', '--plain', '--no-pager')
    if listing is None:
        raise OSError
    names = [line.split()[0] for line in listing.splitlines() if line.strip()]
    names = [n for n in names if NAME.fullmatch(n) and n.endswith(('.service', '.timer'))][:200]
    names = list(dict.fromkeys(names + allowed(config)))
    if not names:
        return [], []
    details = run('systemctl', 'show', '--no-pager', '--property=Id,ActiveState,SubState,NRestarts,'
                  'MemoryCurrent,CPUUsageNSec,LastTriggerUSec,NextElapseUSecRealtime', *names)
    if details is None:
        raise OSError
    packages = {k: v for k, v in config.get('packages', {}).items() if NAME.fullmatch(v)}
    versions = {}
    if packages:
        rows = run('dpkg-query', '-W', '-f=$' + '{Package}\t$' + '{Version}\n', *packages.values())
        for line in (rows or '').splitlines():
            package, _, tag = line.partition('\t')
            versions[package] = version(tag)
    services, timers = [], []
    for part in details.split('\n\n'):
        fields = dict(line.split('=', 1) for line in part.splitlines() if '=' in line)
        name = fields.get('Id')
        if name not in names:
            continue
        state = fields.get('ActiveState')
        status = {'active': 'up', 'failed': 'down'}.get(state, 'unknown')
        item = dict(kind='systemd', name=name, state=state, status=status, substate=fields.get('SubState'))
        if name.endswith('.timer'):
            timers.append(dict(item, last=fields.get('LastTriggerUSec'), next=fields.get('NextElapseUSecRealtime')))
            continue
        for prop, field in [('MemoryCurrent', 'memory_bytes'), ('CPUUsageNSec', 'cpu_seconds'), ('NRestarts', 'restarts')]:
            value = fields.get(prop, '')
            if value.isdigit() and int(value) < 2**63:
                item[field] = int(value) / 1e9 if prop == 'CPUUsageNSec' else int(value)
        services.append(dict(item, errors=log_counts('systemd', name, config.get('systemd_logs', [])),
                             version=versions.get(packages.get(name))))
    return services, timers


def save(path, data, shared=False):
    with tempfile.NamedTemporaryFile(mode='w', dir=path.parent, delete=False) as tmp:
        json.dump(data, tmp, allow_nan=False)
        tmp.flush()
        os.fsync(tmp.fileno())
        if shared:
            os.fchmod(tmp.fileno(), 0o640)
    os.replace(tmp.name, path)


def allowed(config):
    if config.get('paused') or not isinstance(config.get('recover'), list):
        return []
    return [n for n in config['recover'] if NAME.fullmatch(n) and n.endswith('.service')][:10]


def valid_command(cmd, names, now):
    return (isinstance(cmd, dict) and cmd.keys() == {'id', 'service', 'action', 'expires'}
            and isinstance(cmd['id'], str) and re.fullmatch(r'[a-f0-9]{32}', cmd['id'])
            and cmd['service'] in names and cmd['action'] == 'restart'
            and type(cmd['expires']) is int and now < cmd['expires'] <= now + 120)


def recover(config, services, commands, history, now):
    """Persist unknown outcome before the only permitted side effect."""
    names = allowed(config)
    counts = history.get('counts', {}) if 30 <= now - history.get('checked', -1000) <= 100 else {}
    failed = {s['name'] for s in services if s['kind'] == 'systemd' and s['state'] == 'failed'}
    counts = {name: counts.get(name, 0) + 1 for name in names if name in failed}
    history.update(checked=now, counts=counts)
    recent = {k: v for k, v in history.get('recent', {}).items() if v['time'] > now - 86400}
    history['recent'] = recent
    replies = []
    attempted = False
    started = time.monotonic()
    for cmd in commands[:10]:
        if not isinstance(cmd, dict) or not isinstance(cmd.get('id'), str):
            continue
        key = cmd['id']
        if key in recent:
            replies.append(recent[key]['receipt'])
            continue
        if not valid_command(cmd, names, now):
            continue
        name = cmd['service']
        reply = dict(id=key, status='failed', message='local_policy_denied')
        replies.append(reply)
        recent[key] = dict(time=now, receipt=reply, service=name)
        if attempted or counts.get(name, 0) < 3 or now - history.get('last', {}).get(name, -3600) < 1800:
            continue
        attempted = True
        current = run('systemctl', 'show', '-p', 'ActiveState', '--value', name)
        if not current or current.strip() != 'failed':
            continue
        history.setdefault('last', {})[name] = now
        reply.update(status='unknown', message='outcome_unconfirmed')
        save(HISTORY, history)
        if cmd['expires'] <= now + time.monotonic() - started:
            reply.update(status='failed', message='expired')
            continue
        if run('systemctl', 'restart', name, timeout=10) is not None:
            current = run('systemctl', 'show', '-p', 'ActiveState', '--value', name)
            if current and current.strip() == 'active':
                reply.update(status='success', message='verified_active')
            elif current and current.strip() == 'failed':
                reply.update(status='failed', message='verified_failed')
    return replies


def requests():
    """The unprivileged client may only supply one short regular file."""
    try:
        fd = os.open(REQUESTS, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(fd, 'rb') as stream:
            if not stat.S_ISREG(os.fstat(fd).st_mode):
                return []
            data = stream.read(2049)
        commands = json.loads(data) if len(data) <= 2048 else []
        return commands if isinstance(commands, list) else []
    except (OSError, ValueError, RecursionError):
        return []


def collect(config, history, now):
    gaps = []
    try:
        services, timers = units(config)
    except OSError:
        services, timers = [], []
        gaps.append('systemd')
    if config.get('docker'):
        try:
            services.extend(containers(config))
        except (OSError, ValueError):
            gaps.append('docker')
    directories = {}
    for alias, path in list(config.get('directories', {}).items())[:8]:
        if not NAME.fullmatch(alias) or not Path(path).is_absolute():
            continue
        prior = history.get('directories', {}).get(alias, {})
        if 0 <= now - prior.get('timestamp', -1000) < 900:
            directories[alias] = prior
            continue
        raw = run('du', '-sx', '-B1', '--', path, timeout=3)
        size = int(raw.split()[0]) if raw and raw.split()[0].isdigit() else None
        item = dict(bytes=size, timestamp=now)
        if size is not None and prior.get('bytes') is not None:
            item['delta'] = size - prior['bytes']
        directories[alias] = item
    history['directories'] = directories
    backups = {alias: backup(spec, now) for alias, spec in config.get('backups', {}).items() if NAME.fullmatch(alias)}
    commands = requests() if allowed(config) else []
    receipts = recover(config, services, commands, history, int(time.time()))
    save(HISTORY, history)
    return dict(inventory_at=now, gaps=gaps, services=services, timers=timers, directories=directories,
                backups=backups, receipts=receipts, allowed_services=allowed(config))


if __name__ == '__main__':
    try:
        settings = json.loads(INVENTORY.read_bytes())
        previous = json.loads(HISTORY.read_bytes()) if HISTORY.exists() else {}
        save(SNAPSHOT, collect(settings, previous, int(time.time())), shared=True)
    except Exception as exc:
        raise SystemExit('Local collection failed: ' + type(exc).__name__)
