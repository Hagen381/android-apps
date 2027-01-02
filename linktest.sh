#!/bin/bash
M=com.google.android.apps.maps
L='https://maps.google.com/?q=Big+Ben,+London&ftid=0x487604c38c8cd1d9:0xb78f2474b9a45aa9&entry=gps&g_st=ic'
P='https://www.google.com/maps/search/?api=1&query=Eiffel+Tower'
adb shell settings put global overlay_display_devices 1192x720/160; sleep 5
D=$(adb shell dumpsys display | grep -oE "mDisplayId=[0-9]+" | grep -oE "[0-9]+" | sort -un | tail -1)
SF=$(adb shell dumpsys SurfaceFlinger --display-id | grep -oE "^Display [0-9]+" | grep -oE "[0-9]+" | tail -1)
shot() { adb exec-out screencap -p -d $SF > bild_$1.png; echo "### $1"; adb shell dumpsys activity activities | grep -E "Display #|topResumed|dat=" | cut -c1-200 | head -7; }
norm() { adb shell am start --display $D -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $M/com.google.android.maps.MapsActivity >/dev/null; }
go() { adb shell "am start --display $D -f $1 -a android.intent.action.VIEW -d '$2' -p $M"; }
norm; sleep 14; adb shell input -d $D tap 549 26; sleep 5; shot 0_start
go 0x10008000 "$L"; sleep 12; shot 1_offen_laeuft_clear
go 0x10000000 "$P"; sleep 12; shot 2_offen_laeuft_ohneclear
adb shell am force-stop $M; sleep 1; go 0x10008000 "$L"; sleep 14; shot 3_offen_frisch
adb shell locksettings set-pin 1234; adb shell input keyevent 223; sleep 2; adb shell input keyevent 224; sleep 2
adb shell dumpsys trust | grep -m1 deviceLocked
adb shell am force-stop $M; norm; sleep 12; shot 4_gesperrt_normal
go 0x10008000 "$L"; sleep 12; shot 5_gesperrt_laeuft_clear
go 0x10000000 "$P"; sleep 12; shot 6_gesperrt_laeuft_ohneclear
adb shell am force-stop $M; sleep 1; go 0x10000000 "$L"; sleep 14; shot 7_gesperrt_frisch
adb exec-out screencap -p > bild_haupt.png
exit 0
