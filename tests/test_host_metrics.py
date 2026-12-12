import tempfile
import threading
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from mydesk import host_metrics


def device(name, received, sent):
    return f'{name}: {received} 0 0 0 0 0 0 0 {sent} 0 0 0 0 0 0 0\n'


class HostMetricsTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.proc = self.root / 'proc'
        (self.proc / 'net').mkdir(parents=True)
        self.write('stat', 'cpu 100 10 10 1000 50 1 2 0 20 0\ncpu0 500 0 0 0\n')
        self.write('meminfo', 'MemTotal:  2000 kB\nMemFree:    10 kB\nMemAvailable: 500 kB\n')
        self.write('loadavg', '0.10 0.30 0.20 1/300 9124\n')
        self.write('uptime', '90212.89 42900.42\n')
        self.write('net/route', 'Iface Destination Gateway Flags RefCnt Use Metric Mask MTU Window IRTT\n'
                   'eth1 00000000 0100000A 0003 0 0 100 00000000 0 0 0\n'
                   'eth0 00000000 0100000A 0003 0 0 10 00000000 0 0 0\n')
        self.write('net/dev', device('eth0', 100, 700) + device('eth1', 500, 200))

    def write(self, name, text):
        (self.proc / name).write_text(text, encoding='ascii')

    def statvfs(self, path):
        self.assertEqual(path, self.root)
        self.assertNotEqual(threading.current_thread(), threading.main_thread())
        return SimpleNamespace(f_blocks=110, f_bfree=50, f_bavail=40)

    async def poll(self, update=None, *, elapsed=1.25):
        async def advance(seconds):
            self.assertEqual(seconds, 1.0)
            self.write('stat', 'cpu 110 11 15 1070 60 2 4 1 27 1\ncpu0 500 0 0 0\n')
            if update:
                update()

        with patch.object(host_metrics, 'sleep', advance), \
                patch.object(host_metrics, 'monotonic', side_effect=[10, 10 + elapsed]), \
                patch('os.statvfs', self.statvfs, create=True):
            return await host_metrics.poll_host_metrics(proc_root=self.proc, disk_root=self.root)

    async def test_snapshot_uses_cpu_deltas_available_memory_df_disk_and_default_route(self):
        def update():
            self.write('net/dev', device('lo', 9000, 9000) + device('docker0', 9000, 9000)
                       + device('veth123', 9000, 9000) + device('eth1', 9000, 9000)
                       + device('eth0', 2600, 1950))

        result = await self.poll(update)
        self.assertEqual(result, dict(
            status='up', cpu=20, ram=75, disk=60, load=[0.1, 0.3, 0.2], uptime=90212, temperature=None,
            network=dict(sent_bytes=1950, received_bytes=2600,
                         sent_bytes_per_second=1000, received_bytes_per_second=2000)))

    async def test_reset_is_unknown_but_idle_traffic_is_zero(self):
        result = await self.poll(lambda: self.write('net/dev', device('eth0', 100, 0)))
        self.assertEqual(result['network'], dict(sent_bytes=0, received_bytes=100,
                                                 sent_bytes_per_second=None, received_bytes_per_second=0))

    async def test_route_change_does_not_subtract_different_interfaces(self):
        def switch():
            self.write('net/route', 'eth1 00000000 0100000A 0003 0 0 1 00000000 0 0 0\n')

        network = (await self.poll(switch))['network']
        self.assertEqual(network, dict(sent_bytes=200, received_bytes=500,
                                       sent_bytes_per_second=None, received_bytes_per_second=None))

    async def test_nonpositive_interval_and_cpu_counter_reset_have_no_rate(self):
        result = await self.poll(lambda: self.write('stat', 'cpu 1 0 1 10 0 0 0 0\n'), elapsed=-1)
        self.assertIsNone(result['cpu'])
        self.assertIsNone(result['network']['received_bytes_per_second'])
        self.assertIsNone(result['network']['sent_bytes_per_second'])

    async def test_only_one_external_interface_is_safe_without_a_default_route(self):
        self.write('net/route', 'lo 00000000 00000000 0001 0 0 0 00000000 0 0 0\n')
        self.write('net/dev', device('lo', 90, 90) + device('docker0', 90, 90)
                   + device('br-aaa', 90, 90) + device('veth123', 90, 90)
                   + device('ens3', 123, 456))
        network = (await self.poll())['network']
        self.assertEqual(network, dict(sent_bytes=456, received_bytes=123,
                                       sent_bytes_per_second=0, received_bytes_per_second=0))

    async def test_disabled_route_or_ambiguous_counters_do_not_fabricate_traffic(self):
        self.write('net/route', 'eth0 00000000 00000000 0201 0 0 0 00000000 0 0 0\n'
                   'eth1 00000000 00000000 0000 0 0 0 00000000 0 0 0\n')
        result = await self.poll()
        self.assertEqual(result['cpu'], 20)
        self.assertEqual(result['network'], dict(sent_bytes=None, received_bytes=None,
                                                sent_bytes_per_second=None, received_bytes_per_second=None))

    async def test_invalid_network_counter_does_not_erase_other_direction(self):
        self.write('net/dev', device('eth0', 2**64, 1024))
        network = (await self.poll(lambda: self.write('net/dev', device('eth0', -1, 3524))))['network']
        self.assertEqual(network, dict(sent_bytes=3524, received_bytes=None,
                                       sent_bytes_per_second=2000, received_bytes_per_second=None))

    def test_availability_requires_linux_and_readable_core_files(self):
        with patch('sys.platform', 'linux'), patch('os.statvfs', self.statvfs, create=True):
            self.assertTrue(host_metrics.host_metrics_available(proc_root=self.proc))
            self.assertFalse(host_metrics.host_metrics_available(proc_root=self.root))
            with patch('os.access', return_value=False):
                self.assertFalse(host_metrics.host_metrics_available(proc_root=self.proc))
        with patch('sys.platform', 'win32'):
            self.assertFalse(host_metrics.host_metrics_available(proc_root=self.proc))

    def test_restricted_proc_files_do_not_break_settings(self):
        with patch('sys.platform', 'linux'), patch('os.statvfs', self.statvfs, create=True), \
                patch.object(Path, 'is_file', side_effect=PermissionError):
            self.assertFalse(host_metrics.host_metrics_available(proc_root=self.proc))

    async def test_missing_aggregate_cpu_reports_safe_reason(self):
        self.write('stat', 'cpu0 10 20 30 40 50\n')
        with self.assertRaisesRegex(host_metrics.HostMetricsError, 'CPU'):
            await self.poll()

    async def test_invalid_available_memory_reports_safe_reason(self):
        self.write('meminfo', 'MemTotal: 10 kB\nMemAvailable: 20 kB\n')
        with self.assertRaisesRegex(host_metrics.HostMetricsError, '内存'):
            await self.poll()

    async def test_invalid_filesystem_reports_safe_reason(self):
        self.statvfs = lambda path: SimpleNamespace(f_blocks=0, f_bfree=1, f_bavail=2)
        with self.assertRaisesRegex(host_metrics.HostMetricsError, '磁盘'):
            await self.poll()

    async def test_invalid_load_and_uptime_do_not_break_snapshot_json(self):
        self.write('loadavg', 'nan 0.5 1.0\n')
        self.write('uptime', '-1 0\n')
        result = await self.poll()
        self.assertEqual(result['load'], [None, None, None])
        self.assertIsNone(result['uptime'])
        self.assertEqual(result['ram'], 75)

    async def test_missing_optional_files_do_not_hide_cpu_and_memory(self):
        self.proc = self.root / 'minimal'
        self.proc.mkdir()
        self.write('stat', 'cpu 100 10 10 1000 50 1 2 0 20 0\n')
        self.write('meminfo', 'MemTotal:  2000 kB\nMemAvailable: 500 kB\n')
        result = await self.poll()
        self.assertEqual((result['cpu'], result['ram'], result['disk']), (20, 75, 60))
        self.assertEqual(result['load'], [None, None, None])
        self.assertIsNone(result['uptime'])
        self.assertTrue(all(value is None for value in result['network'].values()))

    async def test_ipv6_only_default_route_selects_one_uplink(self):
        self.write('net/route', 'Iface Destination Gateway Flags RefCnt Use Metric Mask MTU Window IRTT\n')
        self.write('net/ipv6_route',
                   f'{"0"*32} 00 {"0"*32} 00 fe800000000000000000000000000001 '
                   '00000400 00000000 00000000 00000003 eth1\n')
        network = (await self.poll())['network']
        self.assertEqual((network['sent_bytes'], network['received_bytes']), (200, 500))
