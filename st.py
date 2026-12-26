import subprocess,json,urllib.request,sys
n=sys.argv[1]
try:
    pid=subprocess.check_output('adb shell pidof com.obekt.tracker',shell=True,text=True).split()[0]
    subprocess.run(f'adb forward tcp:9222 localabstract:webview_devtools_remote_{pid}',shell=True,stdout=subprocess.DEVNULL)
    t=[x for x in json.load(urllib.request.urlopen('http://localhost:9222/json')) if x['type']=='page'][0]
    import websocket;w=websocket.create_connection(t['webSocketDebuggerUrl'],suppress_origin=True)
    ex="JSON.stringify({theme:document.documentElement.dataset.theme,isDark:TBBridge.isDark(),mm:matchMedia('(prefers-color-scheme: dark)').matches,html:getComputedStyle(document.documentElement).backgroundColor,cs:getComputedStyle(document.documentElement).colorScheme,body:getComputedStyle(document.body).backgroundColor,ver:(document.documentElement.innerHTML.match(/const VER=(\\d+)/)||[])[1],saved:localStorage.getItem('tb.theme')})"
    w.send(json.dumps({'id':1,'method':'Runtime.evaluate','params':{'expression':ex}}));print(n,json.loads(w.recv())['result']['result'].get('value'))
except Exception as e: print(n,'ERR',e)
