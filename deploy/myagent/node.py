# -*- coding: utf-8 -*-
"""Outbound MyAgent monitor. Python 2.7 compatibility is for read-only CentOS 7 hosts."""
from __future__ import division, print_function, unicode_literals

import io
import json
import os
import re
import signal
import socket
import ssl
import subprocess
import sys
import tempfile
import time
try:
    from urllib.parse import urlsplit
    import http.client as http
except ImportError:
    from urlparse import urlsplit
    import httplib as http


CONFIG = '/etc/myagent/node.json'
SNAPSHOT = '/run/myagent-inventory/snapshot.json'
STATE = '/var/lib/myagent-node/state.json'
REQUESTS = '/var/lib/myagent-node/requests.json'
LOCAL = 'http://127.0.0.1:8791/api/myagent/node'
NAME = re.compile(r'(?!.*(?:secret|password|token|bearer|cookie|api[_-]?key|[a-f0-9]{32}))'
                  r'[a-zA-Z0-9][a-zA-Z0-9_.-]{0,79}\Z', re.I)


def read(path):
    with io.open(path, encoding='utf-8') as stream:
        return stream.read()


def load(path):
    try:
        return json.loads(read(path))
    except (IOError, ValueError):
        return {}


def save(path, data):
    with tempfile.NamedTemporaryFile(dir=os.path.dirname(path), delete=False) as out:
        out.write(json.dumps(data, allow_nan=False).encode('ascii'))
        out.flush()
        os.fsync(out.fileno())
    os.rename(out.name, path)


def metrics(state, proc='/proc'):
    def fields(name):
        return read(os.path.join(proc, name)).splitlines()

    ticks = [int(n) for n in fields('stat')[0].split()[1:9]]
    total, idle = sum(ticks), sum(ticks[3:5])
    previous, prev_idle = state.get('ticks', [0, 0])
    state['ticks'] = [total, idle]
    cpu = 100 * (1 - (idle - prev_idle) / (total - previous)) if total > previous and idle >= prev_idle else None
    mem = dict((row.split(':')[0], int(row.split()[1])) for row in fields('meminfo') if ':' in row)
    avail = mem.get('MemAvailable', mem.get('MemFree', 0) + mem.get('Cached', 0) + mem.get('Buffers', 0))
    fs = os.statvfs('/')
    used = fs.f_blocks - fs.f_bfree
    size = used * fs.f_frsize
    delta = size - state['disk'] if 'disk' in state else None
    state['disk'] = size
    result = dict(cpu=round(cpu, 2) if cpu is not None and 0 <= cpu <= 100 else None,
                  ram=round(100 * (1 - avail / mem['MemTotal']), 2),
                  disk=round(100 * used / (used + fs.f_bavail), 2), disk_bytes=size,
                  disk_delta=delta, uptime=int(float(fields('uptime')[0].split()[0])),
                  load=[float(n) for n in fields('loadavg')[0].split()[:3]])
    try:
        routes = [row.split() for row in fields('net/route') if len(row.split()) >= 8]
        nic = min((int(row[6]), row[0]) for row in routes if row[1] == row[7] == '00000000')[1]
        for line in fields('net/dev'):
            device, _, counters = line.partition(':')
            if device.strip() != nic:
                continue
            rx, tx, now = int(counters.split()[0]), int(counters.split()[8]), int(time.time())
            old = state.get('network', [])
            net = dict(received_bytes=rx, sent_bytes=tx)
            if old and old[0] == nic and now > old[3] and rx >= old[1] and tx >= old[2]:
                net.update(received_bytes_per_second=(rx - old[1]) // (now - old[3]),
                           sent_bytes_per_second=(tx - old[2]) // (now - old[3]))
            state['network'] = [nic, rx, tx, now]
            result['network'] = net
    except (IOError, ValueError, IndexError):
        pass
    return result


def inventory(snapshot, now):
    if not 0 <= now - snapshot.get('inventory_at', -1000) <= 150:
        return dict(inventory_status='stale', services=[], timers=[], receipts=[], allowed_services=[])
    fields = ('inventory_at', 'gaps', 'services', 'timers', 'directories', 'backups', 'receipts', 'allowed_services')
    return dict({k: snapshot[k] for k in fields if k in snapshot}, inventory_status='up')


def failed_unit(name):
    if not NAME.match(name) or not name.endswith('.service') or name.startswith('-'):return {}
    try:
        raw=subprocess.check_output(['timeout','2','systemctl','show','-p','Result','-p','ExecMainStatus',
                                     '-p','Requires',name],stderr=subprocess.STDOUT)
        fields=dict(x.split('=',1) for x in raw.decode('ascii','replace').splitlines() if '=' in x)
        return dict(exit_code=int(fields['ExecMainStatus']),result=fields.get('Result','')[:36],
                    requires=[x for x in fields.get('Requires','').split() if NAME.match(x)][:12])
    except (OSError,ValueError,KeyError,subprocess.CalledProcessError):return {}

def local_probes():
    results={}
    for key,args in [('memory',['free','-m']),('disk',['df','-hT','/','/opt']),
                     ('uptime',['uptime']),('processes',['ps','-eo','pid,ppid,pcpu,pmem','--sort=-pcpu'])]:
        try:
            raw=subprocess.check_output(['timeout','2']+args,stderr=subprocess.STDOUT,
                                        env={'PATH':'/usr/bin:/bin','LC_ALL':'C'})
            rows=[]
            for line in raw.decode('ascii','replace').splitlines()[:16]:
                if key=='memory' and re.match(r'^(Mem|Swap):[\s0-9]+$',line):rows.append(line[:150])
                if key=='disk':
                    fields=line.split()
                    if len(fields)==7 and fields[-1] in ('/','/opt') and all(re.match(r'^[0-9.]+[KMGT%]?$',x) for x in fields[2:6]):
                        rows.append(' '.join(fields[2:]))
                if key=='uptime':
                    load=re.search(r'load average[s]?:\s*([0-9., ]+)$',line)
                    if load:rows.append(load.group(1)[:60])
                if key=='processes':
                    fields=line.split()
                    if len(fields)==4 and fields[0].isdigit() and all(re.match(r'^[0-9.]+$',x) for x in fields[-2:]):
                        rows.append(' '.join([fields[0]]+fields[-2:]))
            results[key]=rows
        except (OSError,subprocess.CalledProcessError):pass
    return results

def legacy_inventory():
    """Read-only diagnostics. The monitor has no systemctl write privileges."""
    services, timers = [], []
    try:
        raw = subprocess.check_output(['timeout', '5', 'systemctl', 'list-units', '--no-pager',
                                       '--no-legend', '--plain'], stderr=subprocess.STDOUT)
        for line in raw.decode('utf8', 'replace').splitlines():
            parts = line.split()
            if len(parts) < 4 or not NAME.match(parts[0]) or not parts[0].endswith(('.service', '.timer')):
                continue
            name, state = parts[0], parts[2]
            status = {'active': 'up', 'failed': 'down'}.get(state, 'unknown')
            dest = services if name.endswith('.service') else timers
            dest.append(dict(name=name, kind='systemd', status=status, state=state))
        for row in [s for s in services if s['status']=='down'][:4]:
            row.update(failed_unit(row['name']))
        status = 'up'
    except (OSError, subprocess.CalledProcessError):
        status = 'unknown'
    out=dict(probes=local_probes(),inventory_status=status, services=services[:200], timers=timers[:100], receipts=[], allowed_services=[])
    try:
        import repair_la
        out.update(kdump=repair_la.snapshot(),kdump_receipt=load(repair_la.RECEIPT))
    except Exception:pass
    return out


def curl(url, data, token):
    # curl 7.29. Never put the URL, payload or token on the command line.
    options = ['url = ' + json.dumps(url)]
    if token:
        options.append('header = ' + json.dumps('Authorization: Bearer ' + token))
    if data is not None:
        options.extend(['header = "Content-Type: application/json"', 'data-binary = ' + json.dumps(data)])
    args = ['/usr/bin/curl', '-q', '-g', '-s', '--proto', '=https', '--connect-timeout', '5',
            '--max-time', '10', '--write-out', '\n%{http_code}', '--config', '-']
    with open(os.devnull, 'wb') as devnull:
        proc = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=devnull,
                                env={'LC_ALL': 'C', 'PATH': '/usr/bin:/bin'})
        try:
            proc.stdin.write(('\n'.join(options) + '\n').encode('ascii'))
            proc.stdin.close()
            data = proc.stdout.read(262145)
            if len(data) > 262144:
                raise ValueError
            rc = proc.wait()
            if rc in (51, 60):
                raise ssl.SSLError()
            if rc == 6:
                raise socket.gaierror()
            if rc == 28:
                raise socket.timeout()
            if rc:
                raise IOError
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
            proc.stdout.close()
    body, _, code = data.rpartition(b'\n')
    return int(code), body, None


def request(url, payload=None, token=None):
    target = urlsplit(url)
    local = url == LOCAL and token and payload is not None
    if (not target.hostname or target.username is not None or target.fragment or
            (not local and target.scheme != 'https') or re.search(r'[\s"\\]', url)):
        raise ValueError
    if token and not re.match(r'[A-Za-z0-9_.~-]{16,256}\Z', token):
        raise ValueError
    data = json.dumps(payload, separators=(',', ':'), allow_nan=False) if payload is not None else None
    if data and len(data) > 250000:
        raise ValueError
    if sys.version_info[0] < 3:
        return curl(url, data, token)
    if local:
        conn = http.HTTPConnection(target.hostname, target.port, timeout=8)
    else:
        conn = http.HTTPSConnection(target.hostname, target.port, timeout=8, context=ssl.create_default_context())
    try:
        conn.connect()
        days = None
        if not local:
            days = int((ssl.cert_time_to_seconds(conn.sock.getpeercert()['notAfter']) - time.time()) // 86400)
        headers = {'Content-Type': 'application/json'} if data else {}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        path = (target.path or '/') + ('?' + target.query if target.query else '')
        conn.request('POST' if data else 'GET', path, body=data, headers=headers)
        res = conn.getresponse()
        return res.status, res.read(262144), days
    finally:
        conn.close()


def legacy_certificate(url):
    """curl 7.29 verifies TLS but lacks an expiry value. Read it if supported."""
    target = urlsplit(url)
    if target.scheme != 'https' or not hasattr(ssl, 'create_default_context'):
        return None
    context = ssl.create_default_context()
    raw = socket.create_connection((target.hostname, target.port or 443), 4)
    try:
        sock = context.wrap_socket(raw, server_hostname=target.hostname)
        try:
            expires = ssl.cert_time_to_seconds(sock.getpeercert()['notAfter'])
            return int((expires - time.time()) // 86400)
        finally:
            sock.close()
    finally:
        raw.close()


def probe(name, spec):
    start = time.time()
    result = dict(name=name, status='down', days_left=None)
    try:
        code, data, days = request(spec['url'])
        result.update(http=code, days_left=days)
        if not 200 <= code < 300:
            result['reason'] = 'http'
        elif spec.get('heartbeat') and json.loads(data).get('ok') is not True:
            result['reason'] = 'heartbeat'
        elif spec.get('contains') and spec['contains'].encode('utf8') not in data:
            result['reason'] = 'content'
        else:
            result['status'] = 'up'
    except ssl.SSLError:
        result['reason'] = 'tls'
    except socket.timeout:
        result['reason'] = 'timeout'
    except socket.gaierror:
        result['reason'] = 'dns'
    except (ValueError, AttributeError):
        result['reason'] = 'invalid'
    except Exception:
        result['reason'] = 'connection'
    result['latency_ms'] = max(0, int((time.time() - start) * 1000))
    if sys.version_info[0] < 3 and result['status'] == 'up':
        try:
            result['days_left'] = legacy_certificate(spec['url'])
        except Exception:
            # A missing second certificate sample cannot undo curl's successful HTTP check.
            pass
    return result


def alerts(issues, config, state):
    url = config.get('alert_url')
    if not url:
        return
    count = state.get('failures', {})
    state['failures'] = {name: min(count.get(name, 0) + 1, 3) for name in issues}
    active = set(state.get('alerted', []))
    new = set(k for k, v in state['failures'].items() if v == 3) - active
    recovered = active - issues
    if state.get('important_only',False) and recovered:
        active -= recovered
        state['alerted']=sorted(active)
        recovered=set()
    if not new and not recovered:
        return
    lines = ['服务器巡检 (' + config['id'] + ')']
    if new:
        lines.append('连续三次异常：' + ', '.join(sorted(new)))
    if recovered:
        lines.append('已恢复：' + ', '.join(sorted(recovered)))
    payload = dict(msg_type='text', content=dict(text='\n'.join(lines)))
    try:
        code, body, _ = request(url, payload)
        if not 200 <= code < 300:
            return
        if urlsplit(url).hostname == 'open.feishu.cn':
            value = json.loads(body).get('code')
            if type(value) is not int or value != 0:
                return
        state['alerted'] = sorted((active | new) - recovered)
    except Exception:
        print('Backup notification unavailable', file=sys.stderr)


def report(config, payload):
    code, body, _ = request(config['url'], payload, config['token'])
    if code != 200:
        raise IOError
    response = json.loads(body)
    if response.get('ok') is not True:
        raise ValueError
    if config.get('id')=='la' and type(response.get('beijing_disk_high')) is bool:
        payload['_disk_alert']=response['beijing_disk_high']
    if config.get('id')=='la' and type(response.get('openai_down')) is bool:
        payload['_api_alert']=response['openai_down']
    if type(response.get('important_only')) is bool:payload['_important_only']=response['important_only']
    commands = []
    if config.get('id')=='la' and response.get('repair_ticket') and payload.get('kdump'):
        import repair_la
        ticket=response['repair_ticket']
        if load(repair_la.INBOX)!=ticket:
            save(repair_la.INBOX,ticket)
            if ticket.get('op') in ('inspect','restart'):
                for _ in range(44):
                    time.sleep(1)
                    receipt=load(repair_la.RECEIPT)
                    if receipt.get('id')==ticket['id']:
                        time.sleep(2)
                        refreshed=dict(payload,timestamp=int(time.time()),kdump_receipt=receipt)
                        for k in ['_disk_alert','_api_alert']:refreshed.pop(k,None)
                        refreshed.update(legacy_inventory())
                        request(config['url'],refreshed,config['token'])
                        break
    for cmd in response.get('commands', [])[:10]:
        if (isinstance(cmd, dict) and set(cmd) == {'id', 'service', 'action', 'expires'}
                and re.match(r'[a-f0-9]{32}\Z', cmd['id']) and cmd['action'] == 'restart'
                and cmd['service'] in payload['allowed_services'] and type(cmd['expires']) is int
                and payload['timestamp'] < cmd['expires'] <= payload['timestamp'] + 130):
            commands.append(cmd)
    return commands


def cycle(config, state):
    sites = [probe(name, spec) for name, spec in sorted(config.get('sites', {}).items())[:10]]
    issues = set(row['name'] for row in sites if row['status'] == 'down')
    now = int(time.time())
    snapshot = legacy_inventory() if sys.version_info[0] < 3 else inventory(load(SNAPSHOT), now)
    services = snapshot['services']
    if len(services) > 180:
        services.sort(key=lambda s: (s['name'] not in snapshot['allowed_services'], s['status'] != 'down',
                                     s['kind'] != 'docker'))
        snapshot['services'] = services[:180]
        snapshot['truncated'] = True
    try:
        host = metrics(state)
    except Exception:
        host = {}
    if host.get('disk', 0) >= 97:
        issues.add('disk')
    payload = dict(snapshot, id=config['id'], timestamp=now, metrics=host, sites=sites)
    try:
        commands = report(config, payload)
        state['important_only']=payload.get('_important_only',state.get('important_only',True))
        if config['id']=='la':
            state['beijing_disk_high']=payload.get('_disk_alert',state.get('beijing_disk_high',False))
            state['openai_down']=payload.get('_api_alert',state.get('openai_down',False))
        if commands:
            save(REQUESTS, commands)
        elif snapshot['receipts']:
            save(REQUESTS, [])
    except Exception:
        issues.add('report')
    if state.get('beijing_disk_high'):issues.add('北京服务器磁盘使用率达到85%')
    if state.get('openai_down'):issues.add('北京服务器 OpenAI 全部线路异常')
    state.setdefault('important_only',True)
    alerts(issues, config, state)
    return 'report' not in issues


def main():
    state = load(STATE)
    while True:
        started = time.time()
        config = load(CONFIG)
        signal.alarm(145)
        try:
            success = cycle(config, state)
            save(STATE, state)
            if not success:
                print('Node report unavailable', file=sys.stderr)
        except Exception as exc:
            print('Node cycle failed: ' + type(exc).__name__, file=sys.stderr)
            success = False
        signal.alarm(0)
        if '--once' in sys.argv:
            return 0 if success else 1
        interval = max(45, min(config.get('interval', 60), 300))
        time.sleep(max(1, min(interval, interval - (time.time() - started))))


if __name__ == '__main__':
    sys.exit(main())
