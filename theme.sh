mkdir -p shots; P=com.obekt.tracker
st(){ sleep ${2:-9}; adb exec-out screencap -p > shots/$1.png; python3 st.py "$1" | tee -a shots/log.txt; }
adb shell cmd uimode night no; adb install -g app.apk
adb shell am start -n $P/.MainActivity; st 1_light 22
adb shell cmd uimode night yes; st 2_to_dark 14
adb shell am force-stop $P; adb shell am start -n $P/.MainActivity; sleep 1; adb exec-out screencap -p > shots/3a_start_dark.png; st 3_start_dark 14
adb shell input keyevent HOME; sleep 2; adb shell cmd uimode night no; sleep 2; adb shell am start -n $P/.MainActivity; st 4_back_light 12
adb shell am force-stop $P; adb shell am start -n $P/.MainActivity; st 5_start_light 14
exit 0
