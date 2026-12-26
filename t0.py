exec(open('t2.py').read().split("for apk in ['app.apk'")[0])
sh('adb uninstall '+P);sh('adb install -g fake.apk');sh('adb shell settings put global tbfd 1');sh('adb logcat -G 16M');sh('adb logcat -c');sh(ST);time.sleep(16)
cam({'multi':True,'max':8,'video':False,'lang':'ru'});time.sleep(7);u=ui();sh('adb logcat -c');tap(pill(u,'3'));time.sleep(4)
open('shots/phys.txt','w').write(sh('adb logcat -d'));log('ok')
