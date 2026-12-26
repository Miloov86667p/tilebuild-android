# Проверочный «сервер»: отдаёт страницу и притворяется базой. Настоящих данных здесь нет.
import http.server,json,re,threading,time
LOG=[];DB={}
class H(http.server.BaseHTTPRequestHandler):
    def log_message(s,*a):pass
    def out(s,c,o,t='application/json'):
        b=o if isinstance(o,bytes) else json.dumps(o).encode();s.send_response(c);s.send_header('Content-Type',t);s.send_header('Content-Length',str(len(b)));s.end_headers();s.wfile.write(b)
    def go(s,m):
        n=int(s.headers.get('Content-Length') or 0);b=s.rfile.read(n) if n else b'';p=s.path
        if p in('/','/index.html') or p.startswith('/?'):return s.out(200,open('check/page.html','rb').read(),'text/html; charset=utf-8')
        if p=='/log':return s.out(200,LOG)
        if p.startswith('/note'):LOG.append(['page',json.loads(b or b'null')]);print('СТРАНИЦА',b.decode()[:400],flush=True);return s.out(200,{})
        if '/token' in p:LOG.append(['token']);return s.out(200,{'id_token':'T','expires_in':'3600'})
        i=p.find('/documents')
        if i<0:return s.out(404,{})
        q=p[i+10:];LOG.append([m,q,json.loads(b) if b else None]);print(m,q,(b or b'').decode()[:260],flush=True)
        if q.endswith(':runQuery'):return s.out(200,[{'document':{'fields':v}} for k,v in DB.items() if '/checkins/' in k] or [{'readTime':'x'}])
        if m=='POST':
            c=re.match(r'(.*)\?documentId=(.*)',q);DB[c[1]+'/'+c[2]]=json.loads(b)['fields'];return s.out(200,{})
        if m=='PATCH':DB[q]=json.loads(b)['fields'];return s.out(200,{})
        if m=='DELETE':DB.pop(q,None);return s.out(200,{})
        return s.out(200,{'fields':DB[q]}) if q in DB else s.out(404,{})
for m in('GET','POST','PATCH','DELETE'):setattr(H,'do_'+m,lambda s,m=m:s.go(m))
http.server.ThreadingHTTPServer(('127.0.0.1',9199),H).serve_forever()
