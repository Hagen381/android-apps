#!/bin/bash
M=com.google.android.apps.maps; K='https://maps.app.goo.gl/AbCdEfGhIjKlMnOp7?g_st=ac'
adb shell settings put global overlay_display_devices 1192x720/160; sleep 6
D=$(adb shell dumpsys display | grep -oE "mDisplayId=[0-9]+" | grep -oE "[0-9]+" | sort -un | tail -1)
adb shell dumpsys package $M | grep -m1 versionName
echo "## Filter"; adb shell dumpsys package $M | grep -E 'Authority: "' | sort | uniq -c | head -40
echo "## Domains"; adb shell pm get-app-links $M | head -40
for o in "-p $M" "" "-n $M/com.google.android.maps.MapsActivity" "-p $M -c android.intent.category.BROWSABLE" "-p com.google.android.gms"; do
  echo "## resolve [$o]"; adb shell "cmd package resolve-activity --brief -a android.intent.action.VIEW -d '$K' $o"
  echo "## start [$o]"; adb shell "am start --display $D -f 0x10008000 -a android.intent.action.VIEW -d '$K' $o"; sleep 7
  adb shell dumpsys activity activities | grep -E "Display #|dat=|Resumed" | cut -c1-230 | head -8
done
adb shell am start -a android.intent.action.VIEW -d "'$K'"; sleep 5; adb shell dumpsys activity activities | grep -E "Display #|dat=|Resumed" | cut -c1-230 | head -8
adb exec-out screencap -p > bild0.png
exit 0
