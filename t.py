import subprocess,json,urllib.request,time,re,sys
P='com.obekt.tracker'
def sh(c): return subprocess.run(c,shell=True,capture_output=True,text=True).stdout
def pid(): return sh('adb shell pidof '+P).split()
def shot(n): subprocess.run(f'adb exec-out screencap -p > shots/{n}.png',shell=True)
def log(*a):
    s=' '.join(str(x) for x in a);print(s);open('shots/log.txt','a').write(s+'\n')
def ev(x,aw=False):
    import websocket
    sh(f'adb forward tcp:9222 localabstract:webview_devtools_remote_{pid()[0]}')
    t=[y for y in json.load(urllib.request.urlopen('http://localhost:9222/json')) if y['type']=='page'][0]
    w=websocket.create_connection(t['webSocketDebuggerUrl'],suppress_origin=True,timeout=40)
    w.send(json.dumps({'id':1,'method':'Runtime.evaluate','params':{'expression':x,'awaitPromise':aw,'returnByValue':True}}))
    r=json.loads(w.recv());w.close();return r['result'].get('result',{}).get('value',r['result'].get('exceptionDetails'))
def ui():
    sh('adb shell uiautomator dump /sdcard/u.xml');x=sh('adb shell cat /sdcard/u.xml');o={}
    for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
        a,b,c,d=map(int,m.groups()[2:])
        for k in (m[1],m[2]):
            if k: o[k]=((a+c)//2,(b+d)//2)
    return o
def tap(p): sh('adb shell input tap %d %d'%p)
G="JSON.stringify([document.documentElement.dataset.theme,getComputedStyle(document.documentElement).backgroundColor,getComputedStyle(document.documentElement).colorScheme,matchMedia('(prefers-color-scheme: dark)').matches,window.__mk||0])"
ST=f'adb shell am start -W -n {P}/.MainActivity'
sh('adb shell cmd uimode night no');sh('adb install -g app.apk');sh('adb logcat -c')
# тема: холодные запуски
for i,m in enumerate(['yes','no','yes','no']):
    sh('adb shell am force-stop '+P);time.sleep(2);sh('adb shell cmd uimode night '+m);time.sleep(2)
    subprocess.Popen(ST,shell=True,stdout=subprocess.DEVNULL);time.sleep(1.1);shot(f'th{i}_{m}_first');time.sleep(14);log('запуск, ночь =',m,'| жив:',bool(pid()),'|',ev(G) if pid() else '-')
# тема: переключение на ходу, без перезагрузки
ev('window.__mk=7');sh('adb shell cmd uimode night yes');time.sleep(3);log('на ходу ночь:',ev(G));shot('th_live_night');sh('adb shell cmd uimode night no');time.sleep(3);log('на ходу день:',ev(G))
sh('adb shell input keyevent HOME');time.sleep(1);sh('adb shell cmd uimode night yes');time.sleep(1);sh(ST);time.sleep(3);log('вернулись ночью:',ev(G))
# камера: отчёт, несколько фото
def cam(cfg):
    ev("window.__r=null;window.__cam=(i,r)=>{window.__r=[i,r]};TBBridge.camera('t1',JSON.stringify(%s));1"%json.dumps(cfg))
FE="(async()=>{const j=JSON.parse(__r[1]),o=[];for(const x of j.f){const b=await(await fetch('/__cam/'+x.n)).blob();if(x.t.startsWith('image')){const m=await createImageBitmap(b);o.push([x.t,b.size,m.width,m.height])}else{const v=document.createElement('video');v.src=URL.createObjectURL(b);await new Promise(r=>{v.onloadedmetadata=r;v.onerror=r;setTimeout(r,8000)});o.push([x.t,b.size,v.videoWidth,v.videoHeight,v.duration])}}return JSON.stringify([j.g,o])})()"
t=time.time();cam({'multi':True,'max':3,'video':False,'lang':'ru'});time.sleep(6);shot('c1_open');u=ui();log('на экране:',list(u))
Z=[k for k in u if k.startswith('Приближение')];log('зум:',Z)
if Z: tap(u[Z[-1]]);time.sleep(1.2);shot('c2_zoom')
tap((540,900));time.sleep(.35);shot('c3_focus');time.sleep(1)
tap(u['Сетка']);time.sleep(.6)
tap(u['Снять']);time.sleep(3.5);tap(u['Снять']);time.sleep(3.5);shot('c4_shots');u2=ui();log('после двух:',list(u2))
k=[x for x in u2 if x.startswith('Готово')]
if k: tap(u2[k[0]])
time.sleep(2);log('ответ:',ev('JSON.stringify(window.__r)'));log('файлы:',ev(FE,True));shot('c5_back')
# чат: фото и видео
cam({'multi':False,'max':1,'video':True,'lang':'uk'});time.sleep(5);shot('c6_chat');u=ui();log('чат:',list(u))
x,y=u['Зняти'];tap((x,y));time.sleep(4);log('фото в чат:',ev(FE,True))
cam({'multi':False,'max':1,'video':True,'lang':'uk'});time.sleep(5);p=subprocess.Popen(f'adb shell input swipe {x} {y} {x} {y} 4500',shell=True);time.sleep(2.6);shot('c7_rec');p.wait();time.sleep(4);log('видео:',ev('JSON.stringify(window.__r)'),ev(FE,True))
# переворот камеры и отмена
cam({'multi':False,'max':1,'video':True,'lang':'ru'});time.sleep(5);u=ui()
if 'Другая камера' in u: tap(u['Другая камера']);time.sleep(3);shot('c8_front')
sh('adb shell input keyevent BACK');time.sleep(2);log('отмена:',ev('JSON.stringify(window.__r)'))
# повороты темы во время камеры, чужой путь
log('чужой путь:',ev("(async()=>[(await fetch('/__cam/..%2F..%2Fshared_prefs%2Ftb.xml')).status,(await fetch('/__cam/net.jpg')).status].join())()",True))
sh(f'adb shell pm revoke {P} android.permission.CAMERA');time.sleep(2);sh(ST);time.sleep(12)
cam({'multi':True,'max':3,'video':False,'lang':'ru'});time.sleep(3);shot('c9_ask')
