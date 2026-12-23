"""Loopback relay for internal Docker networks. Runs as a separate unprivileged user."""
import asyncio
import ipaddress
import json
from pathlib import Path

async def copy(reader,writer):
    try:
        while True:
            part=await asyncio.wait_for(reader.read(65536),90)
            if not part:break
            writer.write(part)
            await writer.drain()
    finally:
        writer.close()

async def forward(reader,writer,dest):
    try:
        other,out=await asyncio.wait_for(asyncio.open_connection(*dest),4)
        await asyncio.gather(copy(reader,out),copy(other,writer),return_exceptions=True)
    except (OSError,TimeoutError):
        pass
    finally:
        writer.close()

async def main(folder):
    live={}
    try:
        while True:
            desired={}
            for p in folder.glob('*.json'):
                try:
                    port,addr,target=json.loads(p.read_text())
                    ip=ipaddress.IPv4Address(addr)
                    if not ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_unspecified:continue
                    if 1024<=port<65536 and 0<target<65536:desired[port]=(addr,target)
                except Exception:continue
            for port,(dest,server) in list(live.items()):
                if dest!=desired.get(port):
                    server.close()
                    await server.wait_closed()
                    del live[port]
            for port,dest in desired.items():
                if port in live:continue
                try:
                    srv=await asyncio.start_server(lambda r,w,d=dest:forward(r,w,d),'127.0.0.1',port)
                    live[port]=(dest,srv)
                except OSError:pass
            await asyncio.sleep(.5)
    finally:
        for dest,server in live.values():server.close()

if __name__=='__main__':asyncio.run(main(Path('/opt/myagent-ops/relay')))
