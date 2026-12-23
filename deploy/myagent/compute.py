"""One short calculation per child in a dedicated disconnected, read-only Linux container."""
import contextlib
import json
import os
from pathlib import Path
import resource
import socket
import subprocess
import sys
import tempfile


def limits():
    for key,value in ((resource.RLIMIT_CPU,3),(resource.RLIMIT_AS,96*1024**2),
                      (resource.RLIMIT_FSIZE,65536),(resource.RLIMIT_NOFILE,32),
                      (resource.RLIMIT_NPROC,1),(resource.RLIMIT_CORE,0)):
        resource.setrlimit(key,(value,value))


def run(code):
    if not isinstance(code,str) or not 0<len(code)<=14000:raise ValueError()
    with tempfile.TemporaryFile(dir='/tmp') as output:
        try:
            result=subprocess.run([sys.executable,'-ISB','-'],cwd='/',env={'LANG':'C.UTF-8'},
                input=code.encode('utf8'),stdout=output,stderr=subprocess.STDOUT,user=65534,
                group=65534,extra_groups=[],close_fds=True,timeout=5,preexec_fn=limits)
        except subprocess.TimeoutExpired:return dict(exit=-1,output='计算超过时间限制')
        output.seek(0)
        return dict(exit=result.returncode,output=output.read(8000).decode('utf8','replace'))


def main():
    path=Path('/compute/python.sock')
    if path.is_socket():path.unlink()
    with socket.socket(socket.AF_UNIX) as server:
        server.bind(str(path))
        path.chmod(0o660)
        server.listen(1)
        while True:
            conn,_=server.accept()
            with conn, contextlib.suppress(Exception),conn.makefile('rb') as stream:
                conn.settimeout(9)
                req=json.loads(stream.readline(65536))
                conn.sendall(json.dumps(run(req['code']),ensure_ascii=False).encode()+b'\n')

if __name__=='__main__':main()
