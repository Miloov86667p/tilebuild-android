import subprocess,json,urllib.request,time,re,sys
exec(open('t.py').read().split("G=\"JSON")[0])
log(sh("adb shell dumpsys media.camera | grep -iE 'Number of camera|Camera ID|Device [0-9]+ maps|physical|zoomRatioRange|Facing|== Camera HAL device|availableFocal' | head -80"))
log(sh("adb shell dumpsys media.camera | grep -A2 -iE 'physicalIds|zoomRatioRange|availableFocalLengths|minimumFocusDistance|physicalSize' | head -120"))
log(sh("adb shell getprop | grep -i camera"))
