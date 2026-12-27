#!/bin/bash
# Запускает приложение в симуляторе: сначала с проверочным сервером, потом настоящий сайт
ID=app.web.tilebuild; mkdir -p shots; APP=$(find dd/Build/Products -name TileBuild.app -path '*iphonesimulator*' | head -1)
xcrun simctl boot $DEV 2>/dev/null; xcrun simctl bootstatus $DEV -b >/dev/null; xcrun simctl install $DEV "$APP"
python3 check/server.py & S=$!; sleep 1
for p in location-always photos-add camera microphone; do xcrun simctl privacy $DEV grant $p $ID; done
xcrun simctl location $DEV set 50.70,30.90
SIMCTL_CHILD_TB_SITE=http://localhost:9199/ SIMCTL_CHILD_TB_API=http://localhost:9199 SIMCTL_CHILD_TB_DWELL=12 xcrun simctl launch $DEV $ID; sleep 14
xcrun simctl io $DEV screenshot shots/1-bridge.png
echo "=== далеко от объектов: наружу ничего не ушло?"; curl -s localhost:9199/log | python3 -c "import json,sys;l=json.load(sys.stdin);print('запросов к базе:',len([x for x in l if x[0] not in('page',)]))"
echo "=== программу свернули, человек пришёл на объект"; xcrun simctl launch $DEV com.apple.Preferences >/dev/null; sleep 2
xcrun simctl location $DEV start --speed=60 50.46,30.54 50.4501,30.5201; sleep 95
curl -s localhost:9199/log | python3 -c "
import json,sys;l=json.load(sys.stdin);c=[x for x in l if x[0]=='POST' and 'checkins?' in x[1]];print('смена началась сама:',len(c),c[:1]);print('место во время смены:',[x[1] for x in l if x[0]=='PATCH'][:3])"
xcrun simctl io $DEV screenshot shots/2-background.png
echo "=== вернулись в программу"; SIMCTL_CHILD_TB_SITE=http://localhost:9199/ xcrun simctl launch $DEV $ID; sleep 4; xcrun simctl io $DEV screenshot shots/3-back.png
curl -s localhost:9199/log | python3 -c "import json,sys;[print(x[1]) for x in json.load(sys.stdin) if x[0]=='page']" | tail -14
xcrun simctl terminate $DEV $ID; kill $S
echo "=== нет связи"; SIMCTL_CHILD_TB_SITE=http://localhost:9198/ xcrun simctl launch $DEV $ID; sleep 6; xcrun simctl io $DEV screenshot shots/4-offline.png; xcrun simctl terminate $DEV $ID
echo "=== настоящий сайт"; xcrun simctl uninstall $DEV $ID; xcrun simctl install $DEV "$APP"
for t in light dark; do xcrun simctl ui $DEV appearance $t; xcrun simctl launch $DEV $ID; sleep 14; xcrun simctl io $DEV screenshot shots/5-$t.png; xcrun simctl terminate $DEV $ID; done
xcrun simctl spawn $DEV log show --last 4m --predicate 'process == "TileBuild" AND messageType == fault' --style compact 2>/dev/null | head -20
