#!/bin/bash
M=com.google.android.apps.maps
see() { echo "### $1"; adb shell dumpsys activity activities | grep -E "Display #|\* Task\{|dat=" | cut -c1-230 | head -24; }
adb install -r app.apk; adb shell settings put global overlay_display_devices 1192x720/160; sleep 6
D=$(adb shell dumpsys display | grep -oE "mDisplayId=[0-9]+" | grep -oE "[0-9]+" | sort -un | tail -1); echo "Zweite Anzeige: $D"
AP=$(adb shell pm path com.molloy.navi | head -1 | sed 's/package://' | tr -d '\r')
adb shell am start -a android.intent.action.VIEW -d "'https://www.google.com/maps/search/?api=1&query=Testort_ALT'" -p $M; sleep 20
adb shell input keyevent 3
adb shell "CLASSPATH=$AP app_process / com.molloy.navi.LinkProbe $D" > probe.txt 2>&1 &
sleep 5
adb shell am start --display $D -n com.android.settings/.Settings; sleep 3
adb shell am start --display $D -a android.intent.action.VIEW -d "'https://www.google.com/maps/search/?api=1&query=Testort_EINS'"; sleep 12
see "Maps lief schon"; adb exec-out screencap -p > bild0.png; 
SF=$(adb shell dumpsys SurfaceFlinger --display-id | grep -oE "^Display [0-9]+" | grep -oE "[0-9]+" | tail -1); adb exec-out screencap -p -d $SF > bild1.png
adb shell am start -a android.intent.action.VIEW -d "'https://example.com/'"; sleep 4
adb shell am start --display $D -a android.intent.action.VIEW -d "'https://www.google.com/maps/search/?api=1&query=Testort_ZWEI'"; sleep 8
see "zweiter Link"; adb shell am start -n com.android.settings/.Settings; adb shell dumpsys activity activities | grep -i controller
sleep 32; echo "=== PROBE"; cat probe.txt; adb shell dumpsys activity activities | grep -i mController; adb logcat -d | grep -iE "LinkProbe|WATCHDOG|system_server.*ANR" | head
exit 0
