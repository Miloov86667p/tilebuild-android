mkdir -p shots; python3 t.py || echo "py rc $?" >> shots/log.txt
adb logcat -d | grep -E "FATAL|AndroidRuntime|CamActivity|has died" | tail -40 > shots/crash.txt; adb logcat -d | grep -iE "camerax|Camera2" | tail -60 > shots/camx.txt
exit 0
