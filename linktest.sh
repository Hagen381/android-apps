#!/bin/bash
# Gesperrtes Handy, Maps auf einer Spiegel-Anzeige wie im Auto: eine Startart je Lauf ($1), genug Zeit zum Laden.
X=$1; M=com.google.android.apps.maps; C=$M/com.google.android.maps.MapsActivity
L='https://maps.google.com/?q=Big+Ben,+London&ftid=0x487604c38c8cd1d9:0xb78f2474b9a45aa9&entry=gps&g_st=ic'
V=v5.1; B=https://github.com/Genymobile/scrcpy/releases/download/$V
curl -sL -o s.tgz $B/scrcpy-linux-x86_64-$V.tar.gz; curl -sL $B/SHA256SUMS.txt | grep linux-x86_64 | sed "s/scrcpy-linux.*/s.tgz/" | sha256sum -c || exit 1
mkdir sc; tar xzf s.tgz -C sc --strip-components=1; sudo apt-get install -y -qq ffmpeg >/dev/null 2>&1
adb shell am start -n $C >/dev/null; sleep 15; adb shell input tap 990 180; sleep 5; adb shell input keyevent 3
if [ $X != offen ]; then adb shell locksettings set-pin 1234; adb shell input keyevent 223; sleep 2; adb shell input keyevent 224; sleep 1; fi
adb shell dumpsys trust | grep -m1 -o "deviceLocked=."
sc/scrcpy --no-window --no-audio --new-display=1192x720/160 --no-vd-system-decorations --no-vd-destroy-content --keep-active --time-limit=75 --record=v.mkv > sc.txt 2>&1 & SP=$!
sleep 6; D=$(grep -oE "id=[0-9]+" sc.txt | tail -1 | cut -d= -f2); echo "Anzeige $D"
norm() { adb shell "am start --display $D -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10000000 -n $C" >/dev/null; }
go() { adb shell "am start --display $D -f $1 -a android.intent.action.VIEW -d '$2' -p $M" | grep -iE "error|warning"; }
adb logcat -c; adb shell am force-stop $M
case $X in
  offen|frisch) go 0x10008000 "$L" ;;
  laeuft) norm; sleep 20; go 0x10008000 "$L" ;;
  geo) norm; sleep 20; go 0x10000000 'geo:0,0?q=Big+Ben,+London' ;;
  navi) norm; sleep 20; go 0x10000000 'google.navigation:q=Big+Ben,+London' ;;
  route) norm; sleep 20; go 0x10008000 'https://www.google.com/maps/dir/?api=1&destination=Big+Ben,+London&travelmode=driving' ;;
  suche) norm; sleep 20; adb shell input -d $D tap 250 32; sleep 5; adb shell input -d $D text 'Big%sBen%sLondon'; sleep 3; adb shell input -d $D keyevent 66 ;;
esac
sleep 24; adb shell dumpsys window | grep -m2 -E "mCurrentFocus=W|KeyguardShowing"; adb shell dumpsys trust | grep -m1 -o "deviceLocked=."
adb logcat -d | grep -iE "keyguard|ActivityTaskManager: START" | grep -iE "maps|dismiss|occlud" | cut -c1-200 | head -12
wait $SP
ffprobe -v error -show_entries format=duration v.mkv | grep dur
ffmpeg -v error -y -sseof -2 -i v.mkv -update 1 bild_$X.png </dev/null; ls bild*; exit 0
