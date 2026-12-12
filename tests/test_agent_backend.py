"""Tests for independent push monitor enrollment and latest host readings."""
import json
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from pathlib import Path

from mydesk.agent import AgentError, AgentStore
from mydesk.backup import Backups
from mydesk.config import Settings
from mydesk.domain import Desk

AGENT = dict(provider='agent', name='洛杉矶', enabled=True, ip='192.0.2.15')
PANEL = dict(provider='1panel', name='面板', url='https://panel.example.com', api_key='panel-key')


class AgentSettingsTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.settings = Settings(self.root/'settings.json')

    def test_network_probe_method_defaults_to_ping_and_accepts_only_known_methods(self):
        node = dict(name='网站', host='example.org')
        network = dict(enabled=True, nodes=[node, dict(node, method='https'), dict(node, method='ping')])
        saved = self.settings.update({'network': network})
        self.assertEqual([n.get('method') for n in saved['network']['nodes']], ['ping', 'https', 'ping'])
        for method in ('http', 'custom', None, True, [], ''):
            with self.subTest(method=method), self.assertRaises(ValueError):
                self.settings.update({'network': dict(network, nodes=[dict(node, method=method)])})

    def test_optional_ip_round_trips_for_each_provider(self):
        sources = dict(local=dict(provider='local', name='本机', ip='2001:0db8::1'),
                       panel=dict(PANEL, ip=' 192.0.2.3 '),
                       beszel=dict(provider='beszel', name='主机组', ip='',
                                   url='https://beszel.example.com', email='a@example.com', password='stored'))
        result = self.settings.update({'server_sources': sources})
        public = result['server_sources']
        self.assertEqual(public['local']['ip'], '2001:db8::1')
        self.assertEqual(public['panel']['ip'], '192.0.2.3')
        self.assertNotIn('ip', public['beszel'])
        self.settings.update({'server_sources': public})
        self.assertEqual(self.settings.value['server_sources']['panel']['api_key'], PANEL['api_key'])
        for ip in ('host.local', '254.0.0.300', 'fe80::12%eth0', '192.0.2.3:22', '192.0.2.3/24', [], 4, None):
            with self.subTest(ip=ip), self.assertRaises(ValueError):
                self.settings.update({'server_sources': {'bad': dict(PANEL, ip=ip)}})

    def test_agent_binding_is_private_and_stable_across_public_settings_updates(self):
        self.settings.update({'server_sources': {'remote': PANEL}})
        result = self.settings.update({'server_sources': {'remote': AGENT, 'other': AGENT}})
        entries = self.settings.value['server_sources']
        binding = entries['remote']['agent_id']
        self.assertNotEqual(binding, entries['other']['agent_id'])
        self.assertNotIn(binding, json.dumps(result))
        self.assertNotIn(PANEL['api_key'], self.settings.path.read_text(encoding='utf-8'))
        public = result['server_sources']
        self.assertEqual(public['remote'], dict(AGENT, credential_set=False))
        public['remote'].update(name='新名称', ip='2001:db8::2', enabled=False)
        self.settings.update({'server_sources': public})
        self.assertEqual(Settings(self.settings.path).value['server_sources']['remote']['agent_id'], binding)
        self.settings.update({'server_sources': {}})
        self.settings.update({'server_sources': {'remote': AGENT}})
        self.assertNotEqual(self.settings.value['server_sources']['remote']['agent_id'], binding)

    def test_agent_rejects_client_bindings_credentials_paths_and_malformed_ips(self):
        for key, value in [('agent_id', 'f'*32), ('token', 'test'), ('url', 'https://example.com'),
                           ('proc_root', '/tmp'), ('password', ''), ('api_key', 'key'), ('ip', 'host:443')]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.settings.update({'server_sources': {'remote': {**AGENT, key: value}}})

    def test_backup_matches_agents_by_source_id_without_exporting_or_injecting_bindings(self):
        self.settings.update({'server_sources': {'one': AGENT, 'two': AGENT}})
        password = 'independent-test-password'
        backups = Backups(self.settings, self.root)
        blob = backups.export(password)
        self.assertEqual(backups.decrypt(blob, password)['settings']['server_sources'], {'one': AGENT, 'two': AGENT})
        original = self.settings.value['server_sources']
        self.settings.update({'server_sources': {'one': dict(AGENT, name='改名'), 'two': AGENT}})
        preview = backups.preview(blob, password, 'merge', 'session')
        self.assertEqual(preview['counts']['server_sources'], dict(added=0, updated=2, removed=0))
        backups.apply(preview['preview_id'], 'session', False)
        self.assertEqual(self.settings.value['server_sources'], original)
        fresh = Settings(self.root/'new.json')
        restore = Backups(fresh, self.root)
        preview = restore.preview(blob, password, 'replace', 'session')
        restore.apply(preview['preview_id'], 'session', True)
        self.assertNotEqual(fresh.value['server_sources']['one']['agent_id'], original['one']['agent_id'])


NOW = datetime(2026, 12, 12, 9, 30, tzinfo=timezone.utc)
SAMPLE = dict(status='up', cpu=14, ram=67.2, disk=80, uptime=80, load=[0.1, 0.2, 0.3], temperature=None,
              network=dict(sent_bytes=321, received_bytes=432, sent_bytes_per_second=23.7, received_bytes_per_second=0))


def report(at=NOW, **fields):
    return {'timestamp': int(at.timestamp()), 'metrics': {**SAMPLE, **fields}}


class AgentStoreTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        self.settings = Settings(root/'settings.json')
        self.settings.update({'server_sources': {'a': AGENT, 'b': AGENT, 'panel': PANEL}})
        self.config = self.settings.value
        self.spec = self.config['server_sources']['a']
        self.desk = Desk(root/'desk.sqlite3')
        self.agents = AgentStore(self.desk)

    def enroll(self, key='a', now=NOW):
        issued = self.agents.issue(key, self.config['server_sources'][key], now)
        return self.agents.enroll(self.config, issued['code'], now)['token']

    def assert_rejected(self, status, fn, *args):
        with self.assertRaises(AgentError) as error:
            fn(*args)
        self.assertEqual(error.exception.status, status)
        self.assertNotIn(str(args[1]), str(error.exception))

    def test_pending_enrollment_grace_and_first_report_timeout(self):
        later = NOW + timedelta(days=1)
        for spec in (None, PANEL, dict(self.spec, enabled=False)):
            self.assert_rejected(400, self.agents.issue, 'a', spec, NOW)
        self.agents.issue('a', self.spec, NOW)
        pending = self.agents.row('a', self.spec, later)
        self.assertTrue(pending['retrying'])
        self.assertNotIn('error', pending)
        self.assertIsNone(pending['updated_at'])
        self.enroll(now=later)
        waiting = self.agents.row('a', self.spec, later + timedelta(seconds=179))
        self.assertTrue(waiting['retrying'])
        self.assertEqual(waiting['status'], 'unknown')
        expired = self.agents.row('a', self.spec, later + timedelta(seconds=180))
        self.assertEqual(expired['status'], 'down')
        self.assertFalse(expired.get('retrying'))
        self.assertIsNone(expired['cpu'])
        self.assertIsNone(expired['updated_at'])

    def test_one_use_code_expiry_concurrent_enrollment_and_rotation(self):
        issued = self.agents.issue('a', self.spec, NOW)
        self.assertRegex(issued['code'], r'^[A-Za-z0-9_-]{43}$')
        self.assertEqual(issued['expires_at'], (NOW + timedelta(minutes=10)).isoformat())
        self.assert_rejected(401, self.agents.enroll, self.config, issued['code'], NOW + timedelta(minutes=10))
        second = self.agents.issue('a', self.spec, NOW)['code']
        third = self.agents.issue('a', self.spec, NOW)['code']
        self.assert_rejected(401, self.agents.enroll, self.config, second, NOW)
        with ThreadPoolExecutor(max_workers=2) as pool:
            jobs = [pool.submit(self.agents.enroll, self.config, third, NOW) for _ in range(2)]
        self.assertEqual(sorted(job.exception().status if job.exception() else 200 for job in jobs), [200, 401])
        active = next(job.result() for job in jobs if not job.exception())
        self.assertEqual(active['id'], 'a')
        self.assertRegex(active['token'], r'^[A-Za-z0-9_-]{43}$')
        previous = active['token']
        fresh = self.agents.issue('a', self.spec, NOW)['code']
        self.agents.report(self.config, previous, report(), NOW)
        current = self.agents.enroll(self.config, fresh, NOW)['token']
        self.assert_rejected(401, self.agents.report, self.config, previous, report(), NOW)
        self.assertEqual(self.agents.report(self.config, current, report(), NOW)['id'], 'a')
        with self.desk.connect() as db:
            data = str(list(db.iterdump())) + str(self.settings.value) + str(self.agents.rows(self.config, NOW))
        for secret in (previous, current, fresh, third, second):
            self.assertNotIn(secret, data)

    def test_receipt_time_downtime_last_reading_and_automatic_recovery_across_restart(self):
        token = self.enroll()
        receipt = NOW + timedelta(seconds=90)
        self.assertEqual(self.agents.report(self.config, token, report(), receipt),
                         {'id': 'a', 'received_at': receipt.isoformat()})
        self.agents = AgentStore(self.desk)
        online, pending = self.agents.rows(self.config, receipt + timedelta(seconds=179))
        self.assertEqual(online['ip'], AGENT['ip'])
        self.assertEqual((online['id'], online['name'], online['provider']), ('a', AGENT['name'], 'agent'))
        self.assertEqual((online['updated_at'], online['status']), (receipt.isoformat(), 'up'))
        self.assertEqual((pending['id'], pending['status']), ('b', 'unknown'))
        self.assertNotIn(self.spec['agent_id'], json.dumps(online))
        later = receipt + timedelta(seconds=180)
        offline = self.agents.row('a', self.spec, later)
        self.assertEqual(offline, {**online, 'status': 'down'})
        self.agents.report(self.config, token, report(later, cpu=None, load=[None]*3, uptime=None), later)
        recovered = self.agents.row('a', self.spec, later)
        self.assertEqual((recovered['status'], recovered['updated_at']), ('up', later.isoformat()))
        self.assertIsNone(recovered['cpu'])
        self.assertFalse(recovered.get('error'))

    def test_credentials_are_scoped_to_active_sources_and_recreation_clears_last_sample(self):
        token = self.enroll()
        other = self.enroll('b')
        self.assertNotEqual(token, other)
        self.agents.report(self.config, token, report(), NOW)
        code = self.agents.issue('a', self.spec, NOW)['code']
        self.settings.update({'server_sources': {'a': dict(AGENT, enabled=False), 'b': AGENT}})
        disabled = self.settings.value
        self.assert_rejected(401, self.agents.report, disabled, token, report(), NOW)
        self.assert_rejected(401, self.agents.enroll, disabled, code, NOW)
        self.assertEqual([row['id'] for row in self.agents.rows(disabled, NOW)], ['b'])
        self.settings.update({'server_sources': {'b': AGENT}})
        self.settings.update({'server_sources': {'a': AGENT, 'b': AGENT}})
        self.config = self.settings.value
        self.assert_rejected(401, self.agents.report, self.config, token, report(), NOW)
        self.assert_rejected(401, self.agents.enroll, self.config, code, NOW)
        self.assertIsNone(self.agents.rows(self.config, NOW)[0]['updated_at'])
        self.enroll()
        self.assertIsNone(self.agents.rows(self.config, NOW)[0]['cpu'])
        self.assertEqual(self.agents.report(self.config, other, report(), NOW)['id'], 'b')

    def test_replay_and_bad_clocks_do_not_extend_liveness_or_replace_metrics(self):
        token = self.enroll()
        self.agents.report(self.config, token, report(), NOW)
        for offset in (-121, -2, 0, 200):
            at = NOW + timedelta(seconds=offset)
            self.assert_rejected(409, self.agents.report, self.config, token, report(at, cpu=21), NOW + timedelta(seconds=5))
        row = self.agents.row('a', self.spec, NOW + timedelta(seconds=180))
        self.assertEqual((row['status'], row['cpu'], row['updated_at']), ('down', SAMPLE['cpu'], NOW.isoformat()))

    def test_rejects_untrusted_identity_and_unusable_or_unsafe_metrics(self):
        token = self.enroll()
        for bad in ('bad-token', self.enroll('b') + 'x', None, 'X'*43):
            self.assert_rejected(401, self.agents.report, self.config, bad, report(), NOW)
        invalid = [None, {}, {'timestamp': True, 'metrics': SAMPLE}, {'timestamp': 1, 'metrics': {}},
                   dict(report(), id='b'), report(updated_at='2030-01-01'), report(ip='127.0.0.1'),
                   report(status='down'), report(name='forged'), report(cpu=-1), report(cpu=float('nan')),
                   report(ram=None), report(ram=101), report(disk='85%'), report(disk=True),
                   report(load=[1.0]), report(load=[1.0, 2.0, float('inf')]), report(uptime=2**100),
                   report(temperature='private'), report(network='private'), report(network={'sent_bytes': 1<<64}),
                   report(network=dict(SAMPLE['network'], sent_bytes_per_second=-1))]
        for payload in invalid:
            with self.subTest(payload=payload):
                self.assert_rejected(400, self.agents.report, self.config, token, payload, NOW)
        self.assertIsNone(self.agents.row('a', self.spec, NOW)['updated_at'])
        self.agents.report(self.config, token, report(), NOW)
        self.assertEqual(self.agents.row('a', self.spec, NOW)['network'], SAMPLE['network'])
