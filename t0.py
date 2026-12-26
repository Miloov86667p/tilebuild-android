exec(open('t2.py').read().split("for apk in ['app.apk'")[0])
sh('adb install -g fake.apk');sh('adb logcat -c');sh(ST);time.sleep(16)
for i in range(2):
    cam({'multi':True,'max':8,'video':False,'lang':'ru'});time.sleep(6);sh('adb shell input keyevent BACK');time.sleep(2)
log(sh('adb logcat -d -s TBLENS | head -20'));log(sh("adb shell dumpsys media.camera | grep -E 'Physical camera|Device [0-9]'"))
