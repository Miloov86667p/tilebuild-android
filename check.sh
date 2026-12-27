#!/bin/bash
# old.apk: версия со старым ключом; app.apk: новая; evil.apk: подделка, подписанная только старым ключом
set -u; P=com.obekt.tracker; bad(){ echo "ПЛОХО: $1"; exit 1; }
ver(){ adb shell dumpsys package $P | grep -m1 versionCode | tr -d '\r' | sed 's/.*versionCode=\([0-9]*\).*/\1/'; }
adb install old.apk || bad "старая не ставится"; V1=$(ver)
adb shell run-as $P sh -c "'mkdir -p files; echo keep > files/mark'"
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 6
adb install -r app.apk || bad "обновление поверх старой не встало"; V2=$(ver)
echo "версия $V1 -> $V2"; [ "$V2" -gt "$V1" ] || bad "версия не выросла"
[ "$(adb shell run-as $P cat files/mark | tr -d '\r')" = keep ] || bad "данные пропали"
O=$(adb install -r evil.apk 2>&1); echo "подделка: $O"
echo "$O" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE" || bad "подделка старым ключом не отклонена"
adb install -r app.apk || bad "следующее обновление не встало"
run(){ adb logcat -c; adb shell am start -W -n $P/.MainActivity | tr -d '\r'; sleep 15; adb shell pidof $P >/dev/null; }
if ! run; then
  echo "--- журнал новой"; adb logcat -d | grep -E "AndroidRuntime|$P|FATAL|chromium|am_kill|ActivityManager: (Process|Killing|Force)" | tail -60
  adb uninstall $P; adb install old.apk; if run; then echo "СТАРАЯ запускается"; else echo "СТАРАЯ тоже не запускается"; fi
  bad "приложение не запустилось"
fi
adb logcat -d | grep -A5 "FATAL EXCEPTION" | grep -q $P && bad "приложение упало"
echo "ВСЁ ХОРОШО"
