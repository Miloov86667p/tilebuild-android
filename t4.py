src=open('t2.py').read().split("sh('adb shell settings put global hide_error_dialogs 1')\nfor apk")[0]
exec(src)
def names(): return [x for x in ui() if not x.startswith('Приближение')]
sh('adb shell settings put global hide_error_dialogs 1');sh('adb uninstall '+P);log(sh('adb install -g app.apk').strip());sh('adb logcat -c');sh(ST);time.sleep(16)
cam({'multi':True,'max':4,'video':False,'lang':'ru'});time.sleep(5);shot('s1_open');time.sleep(4);u=ui();log('открыта:',list(u))
tap(u['Снять']);time.sleep(4)
tap(u['Камера телефона']);time.sleep(6);shot('s2_stock');v=ui();log('родная камера:',list(v)[:20],sh('adb shell dumpsys activity activities | grep -m1 -i resumedActivity'))
for i in range(3):
    v=ui();k=[x for x in v if x in('NEXT','Next','Got it','OK','While using the app')]
    if not k: break
    tap(v[k[0]]);time.sleep(2)
k=[x for x in ui() if 'hutter' in x];log('спуск:',k)
if k: tap(ui()[k[0]])
else: sh('adb shell input keyevent 27')
time.sleep(4);v=ui();shot('s3_taken');k=[x for x in v if x.lower() in('done','ok')];log('подтвердить:',k,list(v)[:12])
if k: tap(v[k[0]])
time.sleep(5);shot('s4_back');log('вернулись:',names())
u=ui()
if 'Камера телефона' in u:
    tap(u['Камера телефона']);time.sleep(5);sh('adb shell input keyevent BACK');time.sleep(5);log('отмена родной:',names());shot('s5_cancel')
u=ui()
if 'Ночной режим' in u: tap(u['Ночной режим']);time.sleep(6);log('ночь:',names());shot('s6_night');tap(u['Снять']);time.sleep(9);log('ночной снимок:',names())
u=ui();tap(u['Снять']);time.sleep(4);u=ui();d=[x for x in u if x.startswith('Готово')];log('готово',d)
if d: tap(u[d[0]]);time.sleep(2);log('файлы:',ev('JSON.stringify(window.__r)'),ev(FE,True))
cam({'multi':False,'max':1,'video':True,'lang':'uk'});time.sleep(6);u=ui();x,y=u['Зняти'];pr=subprocess.Popen(f'adb shell input swipe {x} {y} {x} {y} 5000',shell=True);pr.wait();time.sleep(5);log('видео:',ev(FE,True) if ev('!!window.__r') else '-','жив',bool(pid()))
