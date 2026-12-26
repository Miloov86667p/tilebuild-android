mkdir -p shots; P=com.obekt.tracker
st(){ sleep ${2:-9}; adb exec-out screencap -p > shots/$1.png; python3 st.py "$1" | tee -a shots/log.txt; }
adb install -g app.apk; adb logcat -c
for m in yes no yes no yes; do i=$((i+1)); adb shell cmd uimode night $m; sleep 3; adb shell am force-stop $P; sleep 3; adb shell am start -W -n $P/.MainActivity | grep -E "Status|Launch"; st ${i}_cold_$m 14; done
adb logcat -d | grep -E "AndroidRuntime|FATAL|obekt|am_crash|Force stopping" | tail -80 > shots/logcat.txt
exit 0
