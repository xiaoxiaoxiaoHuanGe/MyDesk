"""Network-isolated DSH runtime. The host owns credentials, policy and durable turns."""
import contextlib
import http.server
import json
import logging
import os
from pathlib import Path
import select
import re
import socket
import sys
import tempfile
import threading
import urllib.request

LIMIT=8*1024*1024


def overlay(port,provider,model,native=False):
    url='http://127.0.0.1:'+str(port)
    route={'api':'openai-responses' if native else 'openai-completions','apiKeyEnv':'DSH_LOCAL_KEY','baseURL':url+'/v1',
           'models':[dict(id=model,contextWindow=96000,input=['text','image'])],
           'retryPolicy':{'mode':'normal','maxRetries':0}}
    return [
        {'insert':[
            dict(id='llm-pi-ai',name='@deepseek-ai/dsh-llm-pi-ai',config=dict(providers={provider:route})),
            dict(id='mcp-mydesk',name='@deepseek-ai/dsh-mcp-client',
                 config=dict(serverName='mydesk',transport='stdio',command=sys.executable,
                             args=['-I',str(Path(__file__).resolve()),'mcp',url],
                             toolCallTimeoutMs=140000,failOnStartupError=True))
        ]}]


def mcp(url):
    """Tiny MCP stdio server. Only the tools selected for this task exist."""
    for line in sys.stdin:
        msg=json.loads(line)
        if 'id' not in msg:continue
        method=msg.get('method')
        answer=dict(jsonrpc='2.0',id=msg['id'])
        if method=='initialize':
            result=dict(protocolVersion='2025-06-18',capabilities={'tools':{}},
                        serverInfo=dict(name='mydesk',version='1.0'))
        elif method in ('tools/list','tools/call'):
            args=msg.get('params',{}) if method=='tools/call' else {}
            with urllib.request.urlopen(url+'/'+method,data=json.dumps(args).encode(),timeout=135) as response:
                result=json.load(response)
        elif method=='ping':result={}
        else:result=None
        if result is None:answer['error']=dict(code=-32601,message='Unsupported method')
        else:answer['result']=result
        print(json.dumps(answer,ensure_ascii=False),flush=True)


class Relay(http.server.BaseHTTPRequestHandler):
    def log_message(self,*args):pass

    def do_POST(self):
        length=int(self.headers.get('content-length','0'))
        if not 0<length<LIMIT:return self.send_error(413)
        body=json.loads(self.rfile.read(length))
        worker=self.server.worker
        with worker.lock:
            if self.path in ('/v1/chat/completions','/v1/responses'):
                worker.send(dict(kind='model',body=body))
                self.send_response(200)
                self.send_header('Content-Type','text/event-stream')
                self.end_headers()
                while True:
                    packet=worker.read()
                    if packet.get('done'):
                        self.wfile.write(b'data: [DONE]\n\n')
                        return
                    self.wfile.write(b'data: '+packet['chunk'].encode()+b'\n\n')
            if self.path=='/tools/list':
                answer=dict(tools=worker.tools)
            elif self.path=='/tools/call' and body.get('name') in worker.allowed:
                worker.send(dict(kind='tool',name=body['name'],args=body.get('arguments',{})))
                packet=worker.read()
                answer=dict(content=[dict(type='text',text=json.dumps(packet['result'],ensure_ascii=False))],
                            isError=bool(packet.get('error')))
            else:return self.send_error(404)
            self.send_response(200)
            self.send_header('Content-Type','application/json')
            self.end_headers()
            self.wfile.write(json.dumps(answer).encode())


class Server(http.server.ThreadingHTTPServer):
    def handle_error(self,*args):
        # Never emit private prompts, model packets, paths or business results.
        logging.info('Aborted local bridge request')


def workspace(root,key):
    if not isinstance(key,str) or not re.fullmatch('[a-f0-9]{32}',key):raise ValueError('invalid workspace')
    p=root/key
    p.mkdir(mode=0o700,exist_ok=True)
    if p.is_symlink() or not p.is_dir() or p.resolve()!=p:raise ValueError('invalid workspace')
    return p


class Worker:
    def read(self):
        raw=self.stream.readline(LIMIT+1)
        if not raw or len(raw)>LIMIT:raise ConnectionError()
        return json.loads(raw)

    def send(self,data):
        self.stream.write(json.dumps(data,ensure_ascii=False).encode()+b'\n')
        self.stream.flush()

    def approvals(self,harness):
        client=harness.client
        while True:
            try:
                req=client.next_request()
                if req.method!='approval/request':
                    client.respond(req.id,{'outcome':'cancelled'})
                    continue
                with self.lock:
                    self.send(dict(kind='approval',tool=req.payload.get('toolName'),call=req.payload.get('callId')))
                    approved=self.read().get('approved') is True
                client.respond(req.id,{'outcome':'allowed-once' if approved else 'rejected'})
            except Exception:return

    def serve(self,conn,persistent=False):
        from deepseek_harness import DeepSeekHarness
        conn.settimeout(965)
        self.lock=threading.Lock()
        with conn.makefile('rwb') as self.stream, tempfile.TemporaryDirectory(dir='/tmp') as home:
            task=self.read()
            self.tools=task['tools']
            self.allowed={x['name'] for x in self.tools}
            with Server(('127.0.0.1',0),Relay) as srv:
                srv.worker=self
                thread=threading.Thread(target=srv.serve_forever,kwargs={'poll_interval':0.1},daemon=True)
                thread.start()
                patch=Path(home)/'mydesk.yml'
                patch.write_text(json.dumps(overlay(srv.server_port,'mydesk-api',task['model'],task.get('native',False))))
                scratch=Path(home)/'work'
                scratch.mkdir(mode=0o700)
                if persistent and task.get('workspace'):
                    workspace_dir=workspace(Path('/var/lib/mydesk-dsh'),task['workspace'])
                else:workspace_dir=scratch
                harness=DeepSeekHarness(dsh_home=home,cwd=str(workspace_dir),profile='sdk',approval_requests=True,
                    dsh_bin=os.environ.get('MYDESK_DSH_BIN'),patches=(str(patch),),
                    env={'DSH_LOCAL_KEY':'loopback-only','DSH_SYSTEM_PROMPT':task['system']},
                    provider='mydesk-api',model=task['model'],max_tokens=8192,request_timeout_seconds=960)
                finished=threading.Event()
                def monitor():
                    while not finished.wait(0.5):
                        if select.select([conn],[],[],0)[0]:
                            try:
                                if conn.recv(1,socket.MSG_PEEK|socket.MSG_DONTWAIT):continue
                            except BlockingIOError:continue
                            except OSError:pass
                            harness.close()
                            return
                try:
                    threading.Thread(target=monitor,daemon=True).start()
                    with harness:
                        threading.Thread(target=self.approvals,args=(harness,),daemon=True).start()
                        # Use a text prefix controlled by our bridge, never a native slash command.
                        result=harness.run('MyDesk\n'+task['prompt'],time_zone=task.get('zone','Asia/Shanghai'))
                        if result.finish_reason!='completed' or not result.final_response.strip():
                            raise RuntimeError('No completed answer')
                        self.send(dict(kind='end',reply=result.final_response[:18000]))
                except Exception as err:
                    with contextlib.suppress(Exception):
                        self.send(dict(kind='error',code=type(err).__name__))
                finally:
                    finished.set()
                    srv.shutdown()
                    thread.join(timeout=2)


def main():
    os.umask(0o077)
    logging.disable(logging.CRITICAL)
    path=Path('/bridge/worker.sock')
    if path.is_socket():path.unlink()
    with socket.socket(socket.AF_UNIX) as listener:
        listener.bind(str(path))
        listener.listen(4)
        while True:
            conn,_=listener.accept()
            with conn,contextlib.suppress(Exception):
                Worker().serve(conn)


if __name__=='__main__':
    if len(sys.argv)>1 and sys.argv[1]=='mcp':mcp(sys.argv[2])
    elif sys.argv[1:]==['host']:
        os.umask(0o077)
        logging.disable(logging.CRITICAL)
        if os.getuid()==0 or os.environ.get('LISTEN_FDS')!='1':raise SystemExit(2)
        with socket.socket(fileno=3) as listener:
            listener.set_inheritable(False)
            while True:
                conn,_=listener.accept()
                with conn,contextlib.suppress(Exception):
                    Worker().serve(conn,persistent=True)
    elif sys.argv[1:]==['stdio']:
        # One isolated runtime per connection. No host volumes or shared worker socket.
        os.umask(0o077)
        logging.disable(logging.CRITICAL)
        with contextlib.ExitStack() as stack:
            a,b=socket.socketpair()
            stack.enter_context(a)
            stack.enter_context(b)
            def pump():
                try:
                    while data:=os.read(0,65536):a.sendall(data)
                finally:a.shutdown(socket.SHUT_WR)
            def run():
                try:Worker().serve(b)
                finally:b.shutdown(socket.SHUT_WR)
            threading.Thread(target=pump,daemon=True).start()
            thread=threading.Thread(target=run,daemon=True)
            thread.start()
            while data:=a.recv(65536):
                sys.stdout.buffer.write(data)
                sys.stdout.buffer.flush()
    else:main()
