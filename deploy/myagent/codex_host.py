"""Private Unix bridge for a native Codex app-server in a dedicated systemd namespace."""
import asyncio
import os
import re
import socket
import struct
import tempfile
from contextlib import nullcontext
from pathlib import Path

import aiohttp
from aiohttp import web

LIMIT = 32 * 1024 * 1024
CONTROL = Path('/home/codex/control.sock')
LINK = Path('/bridge/host.sock')


async def model(request):
    # The app retains credentials, routing, model selection, budget and usage accounting.
    async with aiohttp.ClientSession(connector=aiohttp.UnixConnector(path='/bridge/model.sock'),
                                     timeout=aiohttp.ClientTimeout(total=420)) as session:
        try:
            async with session.post('http://localhost/responses',data=await request.read(),
                                    allow_redirects=False) as r:
                out=web.StreamResponse(status=r.status,headers={'Content-Type':r.content_type})
                await out.prepare(request)
                async for buf in r.content.iter_any():
                    await out.write(buf)
                return out
        except (aiohttp.ClientError, OSError):
            raise web.HTTPBadGateway() from None


def directory(key):
    if key=='ephemeral':
        return tempfile.TemporaryDirectory(dir='/tmp')
    if not re.fullmatch('[a-f0-9]{32}',key):
        raise web.HTTPBadRequest()
    path=Path('/sessions')/key
    path.mkdir(exist_ok=True,mode=0o700)
    if path.is_symlink() or not path.is_dir() or path.resolve()!=path:
        raise web.HTTPForbidden()
    return nullcontext(str(path))


async def control(request):
    peer=request.transport.get_extra_info('socket')
    _,uid,_=struct.unpack('3i',peer.getsockopt(socket.SOL_SOCKET,socket.SO_PEERCRED,12))
    if uid!=10001:
        raise web.HTTPForbidden()
    with directory(request.match_info['key']) as cwd:
        async with aiohttp.ClientSession(connector=aiohttp.UnixConnector(path=str(CONTROL))) as session:
            async with session.ws_connect('http://localhost/',max_msg_size=LIMIT) as app:
                client=web.WebSocketResponse(max_msg_size=LIMIT)
                await client.prepare(request)
                await client.send_json({'cwd':cwd})
                async def pump(source,target):
                    async for msg in source:
                        if msg.type==aiohttp.WSMsgType.TEXT:
                            await target.send_str(msg.data)
                        else:
                            break
                tasks=[asyncio.create_task(pump(client,app)),asyncio.create_task(pump(app,client))]
                try:
                    await asyncio.wait(tasks,return_when=asyncio.FIRST_COMPLETED)
                finally:
                    for t in tasks:t.cancel()
                    await asyncio.gather(*tasks,return_exceptions=True)
                return client


async def main():
    api=web.Application(client_max_size=LIMIT)
    api.router.add_post('/v1/responses',model)
    http=web.AppRunner(api,access_log=None)
    await http.setup()
    await web.TCPSite(http,'127.0.0.1',19571).start()
    cli=await asyncio.create_subprocess_exec('/opt/codex/native/bin/codex','app-server',
        '--listen','unix://'+str(CONTROL),cwd='/sessions')
    for _ in range(100):
        if CONTROL.is_socket():break
        await asyncio.sleep(.1)
    if not CONTROL.is_socket():raise RuntimeError('Codex control socket unavailable')
    bridge=web.Application()
    bridge.router.add_get('/session/{key}',control)
    server=web.AppRunner(bridge,access_log=None)
    await server.setup()
    LINK.unlink(missing_ok=True)
    await web.UnixSite(server,str(LINK)).start()
    LINK.chmod(0o660)
    try:await cli.wait()
    finally:
        LINK.unlink(missing_ok=True)
        await server.cleanup()
        await http.cleanup()


if __name__=='__main__':
    asyncio.run(main())
