"""An isolated Harness Web Host with synthetic speech, a loopback-only model and a throwaway pairing."""
import json, os, sys, socket, ssl, sqlite3, subprocess as sp, threading, time, uuid, tempfile, shutil, signal
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from urllib.request import Request,build_opener,HTTPSHandler,ProxyHandler
from urllib.error import HTTPError
from contextlib import ExitStack
if not __debug__: raise SystemExit("Run without -O")
code=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(code/'android'))
sys.path.insert(0,str(code/'tools'))
from kit import whisper
import gateway,harness_input as hi,harness_reply as hr
os.umask(0o077)

temp=tempfile.TemporaryDirectory(dir='/private/tmp',prefix='pa-test-')
root=Path(temp.name)
print('Run',root)
address=root/'dsh/pa-lx04/bridge.sock'
assert not address.exists() and address.resolve()!=(Path.home()/'.dsh/pa-lx04/bridge.sock').resolve()
messages=[]
started=threading.Event()
resume=threading.Event()
response='本地联调完成，语音消息已收到。现在试一下第二句。'
class Echo(BaseHTTPRequestHandler):
 def log_message(self,*args): pass
 def do_POST(self):
  assert self.path.endswith('/chat/completions')
  data=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
  messages.append(data['messages'])
  # The title generator may start concurrently. Synchronize only the main turn.
  tool = bool(data.get('tools')) and not started.is_set()
  if tool:
   assert '鲸鲸PA 工作区会话规则' in str(data['messages'])
   started.set()
   if not resume.wait(9): raise TimeoutError("local test model not released")
  common=dict(id='pa-local-test',created=int(time.time()),model='pa-echo-model')
  final=dict(role='assistant',content=response)
  if tool:
   final=dict(role='assistant', content=None, tool_calls=[dict(id='call_read_rules',type='function',
        function=dict(name='read',arguments=json.dumps(dict(file_path='AGENTS.md',limit=1))))])
   if data.get('stream'):
    final['tool_calls'][0]['index']=0
  finish='tool_calls' if tool else 'stop'
  counts=dict(prompt_tokens=12,completion_tokens=10,total_tokens=22)
  if data.get('stream'):
   chunks=[dict(common,object='chat.completion.chunk',choices=[dict(index=0,delta=msg,finish_reason=why)]) for msg,why in [(final,None),({},finish)]]
   chunks[-1]['usage']=counts
   body=(''.join('data: '+json.dumps(frame)+'\n\n' for frame in chunks)+'data: [DONE]\n\n').encode()
   mime='text/event-stream'
  else:
   body=json.dumps(dict(common,object='chat.completion',choices=[dict(index=0,message=final,finish_reason=finish)],usage=counts)).encode()
   mime='application/json'
  self.send_response(200);self.send_header('Content-Type',mime);self.send_header('Content-Length',str(len(body)))
  self.end_headers();self.wfile.write(body)
def wait(fn,sec=42):
 end=time.monotonic()+sec
 while time.monotonic()<end:
  for p in procs: assert p.poll() is None,('test process failed',p.pid)
  try:
   val=fn()
   if val:return val
  except (OSError,sqlite3.OperationalError):pass
  time.sleep(.2)
 raise TimeoutError('test timeout')
def stop(p):
 if p.poll() is None:
  p.terminate()
  try:p.wait(5)
  except sp.TimeoutExpired:p.kill();p.wait()
procs=[]
def run(name,cmd,env):
 with (root/(name+'.log')).open('wb') as out: p=sp.Popen(cmd,cwd=root,env=env,stdout=out,stderr=sp.STDOUT)
 procs.append(p);stack.callback(stop,p);return p
def request(op,**payload):return hi.request(address,dict(op=op,**payload))
with ExitStack() as stack:
 server=stack.enter_context(ThreadingHTTPServer(('127.0.0.1',0),Echo))
 threading.Thread(target=server.serve_forever,daemon=True).start()
 stack.callback(server.shutdown)
 overlay=root/'override.yml'
 overlay.write_text(f"""- id: llm-pi-ai
  config:
    providers:
      pa-echo:
        apiKeyEnv: PA_ECHO_API_KEY
        api: openai-completions
        baseURL: http://127.0.0.1:{server.server_port}/v1
        models:
          - id: pa-echo-model
            name: PA Echo
            contextWindow: 8192
            maxTokens: 1024
            input: [text]
- id: agent-default-model
  config:
    provider: pa-echo
    model: pa-echo-model
- insert:
    - id: pa-lx04-harness
      name: {json.dumps(str(code/"harness/bridge.mjs"))}
      inject: [workspaceController, workspaceRegistry, sessionController, sessions, permissionPresets]
- id: session-log-deepseek
  config:
    enabled: false
""")
 env=dict(PATH=os.environ['PATH'],HOME=str(root),DSH_HOME=str(root/'dsh'),DSH_TELEMETRY_DISABLED='1',
          PA_LX04_WORKSPACE=str(root/'LX04'),PA_ECHO_API_KEY='loopback-test',
          HTTP_PROXY='http://127.0.0.1:9',HTTPS_PROXY='http://127.0.0.1:9',NO_PROXY='127.0.0.1,localhost')
 run('host',['dsh','--profile','web','--patch',str(overlay),'--host','127.0.0.1','--port','0','--no-open'],env)
 wait(lambda:request('status'))
 first=request('init',requestId=str(uuid.uuid4()))['sessionId']
 assert request('status')['workspacePath']==str(root/'LX04')
 assert request('status')['workspaceTitle']=='鲸鲸PA'
 assert (root/'LX04/AGENTS.md').read_bytes()==(code/'harness/whale-rules.md').read_bytes()
 assert request('setup')['configured']
 assert request('status')['active']==first
 print('PASS isolated native Harness, private socket and workspace')
 with socket.socket() as s:
  s.bind(('127.0.0.1',0)); port=s.getsockname()[1]
 dbroot=root/'gateway'
 gateway.prepare(dbroot,'127.0.0.1',port,'127.0.0.1')
 auth={'Authorization':'Bearer '+gateway.config(dbroot)['token']}
 client=build_opener(ProxyHandler({}),HTTPSHandler(context=ssl.create_default_context(cafile=str(dbroot/'mac-ca.pem'))))
 def call(path,content=None,headers=auth):
  try:
   with client.open(Request(f'https://127.0.0.1:{port}'+path,data=content,headers=headers),timeout=8) as r:
    return r.status,r.headers,r.read()
  except HTTPError as e:return e.code,e.headers,b''
 def dbquery(sql):
  with sqlite3.connect(dbroot/'probe.sqlite3') as db:return db.execute(sql).fetchall()
 cmd=[sys.executable,'-B','-u',str(code/'android/gateway.py'),'--state',str(dbroot),'serve','--harness-socket',str(address)]
 # Use local speech fixtures and the local synthesizer only in the isolated test.
 ve=dict(env,PA_WHISPER_MODEL=str(whisper()),HF_HUB_OFFLINE='1')
 gw=run('testgateway',cmd,ve)
 wait(lambda:call('/next')[0]==204)
 assert call('/sessions',headers={})[0]==403
 def listing(): return json.loads(call('/sessions')[2])
 assert listing()['active']==first
 print('PASS authenticated console, unpaired session read denied')
 def phase(view='whale'):
  status,h,_=call('/next',headers={**auth,'X-PA-View':view})
  assert status==204
  return h.get('X-PA-Phase')
 assert phase()=='idle' and phase('particles') is None and phase('') is None
 print('PASS whale workspace, session rule, idle, no particle phase')
 def captions():
  import base64
  status,h,body=call('/next',headers={**auth,'X-PA-Captions':'1'})
  assert status==200
  scale,cues=json.loads(base64.b64decode(h['X-PA-Captions']))
  assert ''.join(c[1] for c in cues)==response and scale==len(response) and len(cues)==2
  print("PASS timed text, two pages + backwards compatible audio-only request")
 def speak(i,target):
  fixture=code/'android/voice/thinking.wav'
  pcm=sp.check_output(['ffmpeg','-v','error','-i',str(fixture),'-ac','1','-ar','16000','-f','s16le','-'])
  assert call('/audio',pcm)[0]==202
  def receipt():
   rows=dbquery("select r.job_id,r.session_id,r.after_seq,r.state,length(j.transcript) from harness_requests r join jobs j on j.id=r.job_id order by r.rowid limit 1 offset "+str(i))
   # submit() commits a pending row before dispatching to Harness.
   return rows if rows and rows[0][3]!='pending' else None
  rows=wait(receipt)
  jid,sid,seq,accepted,length=rows[0]
  assert sid==target and length and accepted=='accepted'
  if i==0:
   try:
    assert started.wait(6)
    assert phase()=='thinking'
    assert phase('particles') is None
    print('PASS live native thinking only on cartoon')
   finally:
    resume.set()
  def final():
   got,_,=hr.voice_turn(hr.history_since(address,sid,seq),jid,seq)
   return got
  last=wait(final)
  assert last[1:]==(response,True),last[0]
  if i==0:
   # Replay only event types and opaque tool IDs, never model text or tool arguments.
   trace=[]
   for ev in hr.history_since(address,sid,seq):
    data=ev['data']
    trace.append(dict(event=dict(type=ev['type'],data=dict(callId=data.get('callId'),
                 message=dict(toolCallId=data.get('message',{}).get('toolCallId'))))))
   sp.run(['node',str(code/'tests/whale-state.mjs'),'--native'],input=json.dumps(trace).encode(),check=True)
  def pending():
   status,h,body=call('/next')
   if status!=200:return
   key=h['X-PA-Job']
   if key==gateway.thinking_id(jid):
    assert call('/played/'+key,b'')[0]==204
    return
   assert key==hr.audio_id(jid,0) and len(body)>512 and h.get_content_type()=='audio/mpeg'
   assert not h.get('X-PA-Captions')
   captions()
   return key
  clip=wait(pending)
  assert call('/played/'+clip,b'')[0]==204
  assert phase()=='idle'
  print('PASS',i,'local Whisper characters',length,'native rpcId matched, final sequence',last[0],'queued and acknowledged')
  return jid
 speak(0,first)
 new='/sessions/new/'+uuid.uuid4().hex
 assert call(new,b'')[0]==204 and call(new,b'')[0]==204
 second=listing()['active']
 assert first!=second and len(listing()['sessions'])==2
 speak(1,second)
 assert call('/sessions/select/'+first,b'')[0]==204
 assert listing()['active']==first
 print('PASS button creation dedup, session selection and original binding')
 assert call('/replay/latest/'+uuid.uuid4().hex,b'')[0]==204
 status,h,b=call('/next')
 assert status==200 and len(b)>512
 captions()
 assert call('/stopped/'+h['X-PA-Job'],b'')[0]==204
 stop(gw);procs.remove(gw)
 run('restart',cmd,ve)
 wait(lambda:call('/next')[0]==204)
 assert listing()['active']==first and len(listing()['sessions'])==2
 assert len(dbquery('select * from harness_replies'))==2
 print('PASS replay, stop and restart. Local model requests',len(messages))
