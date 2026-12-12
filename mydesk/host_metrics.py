"""Read the Linux host's kernel counters in the server's network namespace."""

import math
import os
import sys
from asyncio import sleep, to_thread
from pathlib import Path
from time import monotonic
from typing import NamedTuple


class HostMetricsError(ValueError):
    """A host monitoring error safe to show to the client."""


def host_metrics_available(*, proc_root=Path('/proc')) -> bool:
    """Check basic Linux support without taking a sample or waiting for a delta."""
    if sys.platform != 'linux' or not hasattr(os, 'statvfs'):
        return False
    proc = Path(proc_root)
    try:
        return all(path.is_file() and os.access(path, os.R_OK) for path in (proc / 'stat', proc / 'meminfo'))
    except OSError:
        return False


class _Sample(NamedTuple):
    time: float
    total: int
    idle: int
    interface: str | None
    sent: int | None
    received: int | None


def _external(name):
    return name != 'lo' and not name.startswith(('docker', 'veth', 'br-', 'virbr', 'cni', 'flannel', 'podman'))


def _network_lines(path):
    try:
        return path.read_text(encoding='utf-8', errors='surrogateescape').splitlines()
    except OSError:
        return []


def _default_interface(net):
    for table in ('route', 'ipv6_route'):
        routes = []
        for line in _network_lines(net / table):
            fields = line.split()
            try:
                if table == 'route' and len(fields) >= 8 and fields[1] == fields[7] == '00000000':
                    name, flags, metric = fields[0], int(fields[3], 16), int(fields[6])
                elif table == 'ipv6_route' and len(fields) >= 10 and fields[0] == '0' * 32 and fields[1] == '00':
                    name, flags, metric = fields[9], int(fields[8], 16), int(fields[5], 16)
                else:
                    continue
            except ValueError:
                continue
            if flags & 1 and not flags & 0x200 and _external(name):  # UP, not REJECT
                routes.append((metric, name))
        if routes:
            return min(routes)[1]
    return None


def _counter(value):
    if len(value) > 20 or not value.isdecimal():
        return None
    count = int(value)
    return count if count < 2**64 else None


def _network(net):
    interface = _default_interface(net)
    devices = {}
    for line in _network_lines(net / 'dev'):
        name, _, data = line.partition(':')
        name, fields = name.strip(), data.split()
        if len(fields) >= 9 and _external(name):
            devices[name] = _counter(fields[8]), _counter(fields[0])
    # Avoid summing traffic across bridges, tunnels and their underlying links.
    if interface is None and len(devices) == 1:
        interface = next(iter(devices))
    return interface, *devices.get(interface, (None, None))


def _sample(proc):
    try:
        with (proc / 'stat').open(encoding='ascii') as stream:
            fields = stream.readline().split()
        # Guest and guest_nice are included in user and nice. I/O wait counts as idle.
        ticks = [int(value) for value in fields[1:9]]
        if len(ticks) < 5 or fields[0] != 'cpu' or min(ticks) < 0:
            raise ValueError
    except (OSError, ValueError) as exc:
        raise HostMetricsError('无法读取本机 CPU 数据，请检查 Linux 系统监控权限') from exc
    interface, sent, received = _network(proc / 'net')
    return _Sample(monotonic(), sum(ticks), ticks[3] + ticks[4], interface, sent, received)


def _traffic(first, last):
    elapsed = last.time - first.time

    def rate(before, after):
        if first.interface != last.interface or elapsed <= 0 or before is None or after is None or after < before:
            return None
        return (after - before) / elapsed

    return dict(sent_bytes=last.sent, received_bytes=last.received,
                sent_bytes_per_second=rate(first.sent, last.sent),
                received_bytes_per_second=rate(first.received, last.received))


def _memory_percent(proc):
    memory = {}
    try:
        for line in (proc / 'meminfo').read_text(encoding='ascii').splitlines():
            key, _, fields = line.partition(':')
            if key in ('MemTotal', 'MemAvailable'):
                memory[key] = int(fields.split()[0])
        total, available = memory['MemTotal'], memory['MemAvailable']
        if total <= 0 or not 0 <= available <= total:
            raise ValueError
        return 100 * (total - available) / total
    except (OSError, ValueError, IndexError, KeyError) as exc:
        raise HostMetricsError('无法读取本机内存数据，请检查 Linux 系统监控权限') from exc


def _disk_percent(disk):
    try:
        stats = os.statvfs(disk)
        # Like df, exclude blocks reserved for the superuser from usable space.
        used = stats.f_blocks - stats.f_bfree
        if used < 0 or stats.f_bavail < 0 or used + stats.f_bavail == 0:
            raise ValueError
        return 100 * used / (used + stats.f_bavail)
    except (OSError, ValueError, AttributeError) as exc:
        raise HostMetricsError('无法读取本机磁盘数据，请检查根分区访问权限') from exc


def _read_values(path, count):
    try:
        values = [float(v) for v in path.read_text(encoding='ascii').split()[:count]]
        if len(values) == count and all(math.isfinite(v) and v >= 0 for v in values):
            return values
    except (OSError, ValueError):
        pass
    return [None] * count


def _snapshot(proc, disk, first):
    last = _sample(proc)
    total = last.total - first.total
    idle = last.idle - first.idle
    cpu = 100 * (total - idle) / total if total > 0 and 0 <= idle <= total else None
    uptime = _read_values(proc / 'uptime', 1)[0]
    return dict(status='up', cpu=cpu, ram=_memory_percent(proc), disk=_disk_percent(disk),
                load=_read_values(proc / 'loadavg', 3), uptime=int(uptime) if uptime is not None else None,
                temperature=None, network=_traffic(first, last))


async def poll_host_metrics(*, proc_root=Path('/proc'), disk_root=Path('/'), interval=1.0):
    """Measure CPU and traffic over one interval, including on the first poll."""
    proc = Path(proc_root)
    first = await to_thread(_sample, proc)
    await sleep(interval)
    return await to_thread(_snapshot, proc, disk_root, first)
