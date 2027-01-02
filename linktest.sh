#!/bin/bash
M=com.google.android.apps.maps; K='https://maps.app.goo.gl/XvXukVhZNT7tQHY29?g_st=ac'
see() { echo "### $1"; adb shell dumpsys activity activities | grep -E "Display #|dat=" | cut -c1-230 | head -8; }
adb install -r app.apk; adb shell settings put global overlay_display_devices 1192x720/160; sleep 6
D=$(adb shell dumpsys display | grep -oE "mDisplayId=[0-9]+" | grep -oE "[0-9]+" | sort -un | tail -1)
AP=$(adb shell pm path com.molloy.navi | head -1 | sed 's/package://' | tr -d '\r')
echo "## direkt ohne Wache"; adb shell "am start --display $D -f 0x10008000 -a android.intent.action.VIEW -d '$K' -p $M"; sleep 6; see direkt
adb shell input keyevent 3
adb shell "CLASSPATH=$AP app_process / com.molloy.navi.LinkProbe $D" > probe.txt 2>&1 &
sleep 5; adb shell am start --display $D -n com.android.settings/.Settings; sleep 3
adb shell am start --display $D -a android.intent.action.VIEW -d "'$K'"; sleep 15; see "Kurzlink mit Wache"
adb exec-out screencap -p > bild0.png
SF=$(adb shell dumpsys SurfaceFlinger --display-id | grep -oE "^Display [0-9]+" | grep -oE "[0-9]+" | tail -1); adb exec-out screencap -p -d $SF > bild1.png
sleep 22; echo "=== PROBE"; cat probe.txt
exit 0
