mkdir -p shots; python3 probe.py || echo "probe rc $?" >> shots/log.txt
timeout 900 python3 t2.py || echo "py rc $?" >> shots/log.txt
adb logcat -d | grep -E "FATAL|AndroidRuntime|has died" | tail -40 > shots/crash.txt; adb logcat -d | grep -iE "camerax|Camera2|CaptureSession" | tail -120 > shots/camx.txt
exit 0
