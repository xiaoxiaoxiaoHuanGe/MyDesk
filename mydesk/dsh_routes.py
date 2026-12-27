"""Independent OpenAI egress, no changes to provider selection or the mail listener."""
import asyncio
import time
from urllib.parse import urlsplit

import aiohttp

from .assistant_store import DEFAULTS


async def public_probe(port):
    start=time.monotonic()
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=5),
                                         cookie_jar=aiohttp.DummyCookieJar()) as session:
            async with session.get('https://api.openai.com/v1/models', allow_redirects=False,
                                   proxy=f'http://127.0.0.1:{port}') as response:
                if response.status in (200,401) and 'json' in response.headers.get('Content-Type',''):
                    return round((time.monotonic()-start)*1000)
    except (OSError,TimeoutError,aiohttp.ClientError):
        pass
    return None


class Router:
    def __init__(self, paths, notify, probe=public_probe):
        if not 1<=len(paths)<=8 or any(x['port']!=17901+i for i,x in enumerate(paths)):
            raise ValueError('无效的本机代理映射')
        self.paths=[dict(name=r['name'],port=r['port'],ok=0,fail=0,ms=None,ts=0) for r in paths]
        self.notify=notify
        self.probe=probe
        self.current=0
        self.outage=False
        self.round=0
        self.lock=asyncio.Lock()

    def select(self,config):
        if urlsplit(config['base_url']).hostname!='api.openai.com' or config['proxy']!=DEFAULTS['proxy']:
            return config['proxy']
        return 'http://127.0.0.1:'+str(self.paths[self.current]['port'])

    async def alternate(self, config, failed):
        """Choose a different, tested egress for this request only. Never bypass the proxy."""
        if config['base_url'].rstrip('/') != DEFAULTS['base_url'] or config['proxy'] != DEFAULTS['proxy']:
            return None
        routes = {f"http://127.0.0.1:{p['port']}":p for p in self.paths}
        if failed not in routes:
            return None
        now = time.time()
        candidates = {url:p for url,p in routes.items() if url!=failed and
                      (not p['ts'] or p['ms'] is not None or now-p['ts']>600)}
        if not candidates:
            return None
        # The normal background loop samples backups every ten minutes. Re-check older
        # results without keys or a billable payload before using them for failover.
        async def latency(p):
            if p['ms'] is not None and 0 <= now-p['ts'] < 90:
                return p['ms']
            return await self.probe(p['port'])
        measurements = await asyncio.gather(*(latency(p) for p in candidates.values()),return_exceptions=True)
        healthy = [(ms,url) for ms,url in zip(measurements,candidates) if type(ms) is int and ms >= 0]
        return min(healthy)[1] if healthy else None

    def status(self):
        return dict(current=self.paths[self.current]['name'],outage=self.outage,paths=[
            {k:r[k] for k in ('name','ms','ts')} for r in self.paths])

    async def check(self,full=False,manual=False):
        async with self.lock:
            async def measure(idx):
                row=self.paths[idx]
                latency=await self.probe(row['port'])
                row.update(ms=latency,ts=int(time.time()))
                if not manual:
                    row['ok']=0 if latency is None else row['ok']+1
                    row['fail']=0 if latency is not None else row['fail']+1
            done=set(range(len(self.paths))) if full else {0,self.current}
            await asyncio.gather(*(measure(i) for i in done))
            if manual:return self.status()
            before=self.current
            old=self.outage
            if self.paths[before]['fail']>=2 or self.outage:
                await asyncio.gather(*(measure(i) for i in range(len(self.paths)) if i not in done))
                healthy=[i for i,r in enumerate(self.paths) if r['ms'] is not None]
                self.outage=not healthy
                if healthy:self.current=healthy[0]
            elif before and self.paths[0]['ok']>=3:
                self.current=0
            if self.outage!=old or self.current!=before:
                self.notify('OpenAI 线路不可用' if self.outage else 'OpenAI 线路已恢复' if old else 'OpenAI 线路已切换',
                            '所有线路均未通过检测，未切换模型。' if self.outage else '当前线路为 '+self.paths[self.current]['name'])
            return self.status()

    async def run(self):
        while True:
            start=time.monotonic()
            await self.check(self.round%10==0)
            self.round+=1
            await asyncio.sleep(max(1,60-(time.monotonic()-start)))
