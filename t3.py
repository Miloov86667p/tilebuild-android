exec(open('t2.py').read().split("for apk in ['app.apk'")[0])
def fd(v): sh('adb shell settings put global tbfd %s'%v)
def lt(v): sh('adb shell settings put global tblt %s'%v)
def names(): return [x for x in ui() if not x.startswith(('Приближение','Закрыть','Сетка','Вспышка','Галерея','Снять','Другая'))]
sh('adb shell settings put global hide_error_dialogs 1');sh('adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS');sh('adb logcat -G 16M');sh('adb uninstall '+P);log(sh('adb install -g fake.apk').strip());fd(1);lt(5);sh('adb logcat -c');sh(ST);time.sleep(16)
cam({'multi':True,'max':8,'video':False,'lang':'ru'});time.sleep(7);u=ui();log('старт',names());log(sh('adb logcat -d -s TBLENS | grep real'))
tap(pill(u,'3'));time.sleep(1.1);shot('p1_a');time.sleep(.5);shot('p1_b');time.sleep(.6);shot('p1_c');time.sleep(3);shot('p1_d');open('shots/phys.txt','w').write(sh('adb logcat -d'));log(sh('adb logcat -d -s TBLENS | grep -E "HINTS|LANDED"'));log('3× -> теле внутри общей камеры:',names(),lens(2))
tap(u['Снять']);time.sleep(4);shot('p1_shot');log('снимок',lens(1))
sh('adb shell input swipe 540 1500 540 1500 10');time.sleep(1)
# вблизи теле не наводится: возврат к основной
fd(2.95);time.sleep(4);log('стало близко:',names(),lens(1));shot('p2_near')
fd(1);time.sleep(4);log('снова далеко:',names(),lens(1))
fd(2.95);time.sleep(4);fd(1);time.sleep(4);log('после двух возвратов — предложение:',names(),lens(1));shot('p2_offer')
k=[x for x in ui() if x.startswith('Включить')]
if k: tap(ui()[k[0]]);time.sleep(4);log('нажал предложение:',names(),lens(1))
tap(pill(u,'5'));time.sleep(.4);tap(u['Снять']);time.sleep(6);log('5× отдельной камерой, снимок во время смены:',names(),lens(1));shot('p3_5')
tap(pill(u,'10'));time.sleep(9);log('10× не запустится -> назад:',names(),lens(1));shot('p3_10')
tap(pill(u,'0,6'));time.sleep(4);log('0,6×:',names(),lens(1));shot('p4_uw');tap(u['Снять']);time.sleep(4)
tap(pill(u,'1'));time.sleep(4);log('1×:',names(),lens(1))
fd(4.9);time.sleep(4);log('вплотную:',names());shot('p5_chip')
k=[x for x in ui() if x.startswith('Слишком')]
if k: tap(ui()[k[0]]);fd(20);time.sleep(1.3);shot('p5_macro0');time.sleep(3);log('макро:',names(),lens(1));shot('p5_macro');tap(u['Снять']);time.sleep(4);shot('p5_shot')
tap(u['Макро']);fd(1);time.sleep(4);log('макро выкл:',names(),lens(1))
lt(90);tap(pill(u,'3'));time.sleep(4);log('темно, 3×:',names(),lens(1));shot('p6_dark');lt(5)
u2=ui();d=[x for x in u2 if x.startswith('Готово')];log('готово:',d);tap(u2[d[0]]);time.sleep(2);log('ответ:',ev('JSON.stringify(window.__r)'));log('файлы:',ev(FE,True))
# само фото: сохраняем уменьшенные копии
import base64
r=ev("(async()=>{const j=JSON.parse(__r[1]),o=[];for(const x of j.f){const m=await createImageBitmap(await(await fetch('/__cam/'+x.n)).blob()),c=document.createElement('canvas');c.width=300;c.height=400;c.getContext('2d').drawImage(m,0,0,300,400);o.push(c.toDataURL('image/jpeg',.8).split(',')[1])}return JSON.stringify(o)})()",True)
for i,b in enumerate(json.loads(r)): open(f'shots/ph{i}.jpg','wb').write(base64.b64decode(b))
# чат: с телекамеры удержанием видео
cam({'multi':False,'max':1,'video':True,'lang':'uk'});time.sleep(6);u=ui();tap(u['Наближення 3']);time.sleep(5);x,y=u['Зняти'];log('чат на теле:',lens(1),'| подсказка:',[k for k in ui() if 'відео' in k])
pr=subprocess.Popen(f'adb shell input swipe {x} {y} {x} {y} 7000',shell=True);time.sleep(4.5);shot('p7_rec');pr.wait();time.sleep(5);log('видео с теле:',ev('JSON.stringify(window.__r)'),ev(FE,True) if ev('!!window.__r') else '-')
cam({'multi':False,'max':1,'video':True,'lang':'ru'});time.sleep(6);u=ui();tap(u['Приближение 3']);time.sleep(5);tap(u['Снять']);time.sleep(.5);shot('p8_still');time.sleep(4);log('фото с теле в чат:',ev('JSON.stringify(window.__r)'),ev(FE,True) if ev('!!window.__r') else '-')
cam({'multi':False,'max':1,'video':True,'lang':'ru'});time.sleep(6);u=ui();tap(u['Приближение 3']);time.sleep(5);tap(u['Другая камера']);time.sleep(4);log('фронт с теле:',names(),lens(1));tap(u['Другая камера']);time.sleep(4);log('назад:',names(),lens(1))
tap(u['Приближение 3']);time.sleep(4);sh('adb shell input keyevent HOME');time.sleep(3);sh(ST);time.sleep(5);log('свернул и вернулся:',names(),lens(1),'жив',bool(pid()));shot('p9_back')
open('shots/lens.txt','w').write(sh('adb logcat -d -s TBLENS | grep -E "LANDED|real|err"'))
