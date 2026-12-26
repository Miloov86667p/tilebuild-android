exec(open('t.py').read().split("# тема: холодные запуски")[0])
import os
FE="(async()=>{const j=JSON.parse(__r[1]),o=[];for(const x of j.f){const b=await(await fetch('/__cam/'+x.n)).blob();if(x.t.startsWith('image')){const m=await createImageBitmap(b);o.push([x.t,b.size,m.width,m.height])}else{const v=document.createElement('video');v.src=URL.createObjectURL(b);await new Promise(r=>{v.onloadedmetadata=r;v.onerror=r;setTimeout(r,8000)});o.push([x.t,b.size,v.videoWidth,v.videoHeight,v.duration])}}return JSON.stringify([j.g,o])})()"
def cam(cfg): ev("window.__r=null;window.__cam=(i,r)=>{window.__r=[i,r]};TBBridge.camera('t1',JSON.stringify(%s));1"%json.dumps(cfg))
def lens(n=3): return '\n   '.join(x.split('TBLENS')[-1][:230] for x in sh('adb logcat -d -s TBLENS').strip().split('\n')[-n:])
def pill(u,x): return u.get('Приближение '+x)
sh('adb shell settings put global hide_error_dialogs 1')
for apk in ['app.apk']:
    k=apk[0]
    log('=====',apk);sh('adb uninstall '+P);log(sh('adb install -g '+apk).strip());sh('adb logcat -c')
    sh(ST);time.sleep(16)
    cam({'multi':True,'max':6,'video':False,'lang':'ru'});time.sleep(7);shot(k+'1_open');u=ui();log('на экране:',list(u));log(lens(4))
    if apk=='app.apk':
        for q in ['0,6','0,5','2','5','3','10']:
            if pill(u,q): tap(pill(u,q));time.sleep(3);shot(k+'2_'+q.replace(',','_'));log('зум',q,'|',list(ui())[:14])
        tap(u['Снять']);time.sleep(4);tap(u['Снять']);time.sleep(4)
        p=pill(u,'1');sh('adb shell input swipe %d %d %d %d 900'%(p+p));time.sleep(1.5);shot(k+'3_about');log('список камер:',list(ui()));sh('adb shell input keyevent BACK');time.sleep(1)
    else:
        t0=time.time();tap(pill(u,'3'));time.sleep(.75);shot(k+'2_wait');time.sleep(1.2);shot(k+'2_swap');time.sleep(2.5);shot(k+'2_tele3');log('3×:',list(ui())[:14]);log(lens(6))
        tap(u['Снять']);time.sleep(4);shot(k+'2_shot');log('снимок сделан',lens(1))
        tap(pill(u,'5'));time.sleep(.5);tap(u['Снять']);time.sleep(5);shot(k+'3_tele5');log('5× и снимок во время смены:',list(ui())[:14]);log(lens(2))
        tap(pill(u,'10'));time.sleep(9);shot(k+'4_bad');log('10× (не запустится):',list(ui())[:14]);log(lens(3))
        tap(pill(u,'0,6'));time.sleep(3.5);shot(k+'5_uw');log('0,6×:',list(ui())[:14]);log(lens(1))
        tap(pill(u,'1'));time.sleep(3.5);log('1×:',lens(1))
        tap(u['Макро']);time.sleep(1.6);shot(k+'6_macro1');time.sleep(2.4);shot(k+'6_macro');log('макро:',list(ui())[:14]);log(lens(1));tap(u['Снять']);time.sleep(4)
        tap(u['Макро']);time.sleep(3.5);log('макро выкл:',lens(1))
        p=pill(u,'1');sh('adb shell input swipe %d %d %d %d 900'%(p+p));time.sleep(1.5);shot(k+'7_about');log('список камер:',list(ui()));sh('adb shell input keyevent BACK');time.sleep(1)
    u2=ui();d=[x for x in u2 if x.startswith('Готово')];log('готово:',d)
    if d: tap(u2[d[0]]);time.sleep(2);log('ответ:',ev('JSON.stringify(window.__r)'));log('файлы:',ev(FE,True))
    # чат: видео удержанием, для придуманных объективов — прямо с телекамеры
    cam({'multi':False,'max':1,'video':True,'lang':'uk'});time.sleep(6);u=ui();x,y=u['Зняти']
    for q in ['3','2']:
        if u.get('Наближення '+q): tap(u['Наближення '+q]);time.sleep(4);break
    shot(k+'8_chat');log('чат:',list(ui()));log(lens(1))
    pr=subprocess.Popen(f'adb shell input swipe {x} {y} {x} {y} 6500',shell=True);time.sleep(4);shot(k+'9_rec');pr.wait();time.sleep(5);log('видео:',ev('JSON.stringify(window.__r)'),ev(FE,True) if ev('!!window.__r') else '-')
    cam({'multi':False,'max':1,'video':True,'lang':'ru'});time.sleep(5);u=ui()
    if 'Другая камера' in u: tap(u['Другая камера']);time.sleep(4);shot(k+'a_front');log('фронтальная:',list(ui()));tap(u['Другая камера']);time.sleep(4);shot(k+'b_back');log('назад:',list(ui()))
    tap(u['Снять']);time.sleep(4);log('фото в чат:',ev('JSON.stringify(window.__r)'),ev(FE,True) if ev('!!window.__r') else '-','| жив',bool(pid()))
    open('shots/lens_%s.txt'%k,'w').write(sh('adb logcat -d -s TBLENS'))
