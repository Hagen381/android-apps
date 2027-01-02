#!/bin/bash
# Gesperrtes Handy, Maps auf einer Spiegel-Anzeige wie im Auto: welche Startart zeigt den Ort?
M=com.google.android.apps.maps; C=$M/com.google.android.maps.MapsActivity
L='https://maps.google.com/?q=Big+Ben,+London&ftid=0x487604c38c8cd1d9:0xb78f2474b9a45aa9&entry=gps&g_st=ic'
P='https://www.google.com/maps/search/?api=1&query=Eiffel+Tower'
G='geo:0,0?q=Big+Ben,+London'
V=v5.1; B=https://github.com/Genymobile/scrcpy/releases/download/$V
curl -sL -o s.tgz $B/scrcpy-linux-x86_64-$V.tar.gz; curl -sL $B/SHA256SUMS.txt | grep linux-x86_64 | sed "s/scrcpy-linux.*/s.tgz/" | sha256sum -c || exit 1
mkdir sc; tar xzf s.tgz -C sc --strip-components=1; sudo apt-get install -y -qq ffmpeg >/dev/null 2>&1
adb shell am start -n $C >/dev/null; sleep 12; adb shell input tap 990 180; sleep 3; adb shell input keyevent 3
adb shell locksettings set-pin 1234; adb shell input keyevent 223; sleep 2; adb shell input keyevent 224; sleep 1
adb shell dumpsys trust | grep -m1 -o "deviceLocked=."
sc/scrcpy --no-window --no-audio --new-display=1192x720/160 --no-vd-system-decorations --no-vd-destroy-content --keep-active --time-limit=150 --record=v.mkv > sc.txt 2>&1 & SP=$!
sleep 6; T0=$(date +%s); D=$(grep -oE "id=[0-9]+" sc.txt | tail -1 | cut -d= -f2); echo "Anzeige $D"; cat sc.txt | tail -5
N=0; mark() { N=$((N+1)); echo "$N $1 $(( $(date +%s) - T0 ))" | tee -a marken.txt; adb shell dumpsys window | grep -m3 -iE "mCurrentFocus|KeyguardShowing|mOccluded"; }
norm() { adb shell "am start --display $D -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10000000 -n $C"; }
go() { adb shell "am start --display $D -f $1 -a android.intent.action.VIEW -d '$2' $3" | grep -i error; }
adb logcat -c
adb shell am force-stop $M; norm >/dev/null; sleep 11; mark normal
go 0x10008000 "$L" "-p $M"; sleep 10; mark laeuft_clear
adb shell am force-stop $M; norm >/dev/null; sleep 9; go 0x10000000 "$P" "-p $M"; sleep 9; mark laeuft_ohneclear
adb shell am force-stop $M; go 0x10008000 "$L" "-p $M"; sleep 11; mark frisch_clear
adb shell am force-stop $M; go 0x10000000 "$L" "-n $C"; sleep 11; mark frisch_direkt
adb shell am force-stop $M; norm >/dev/null; sleep 9; go 0x10000000 "$G" "-p $M"; sleep 11; mark laeuft_geo
adb shell am force-stop $M; go 0x10000000 "$G" "-p $M"; sleep 13; mark frisch_geo
adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 1; adb shell input text 1234; adb shell input keyevent 66; sleep 6; mark nach_entsperren
adb logcat -d | grep -iE "keyguard|ActivityTaskManager: START" | grep -iE "maps|dismiss|occlud" | cut -c1-220 | head -30
wait $SP; tail -3 sc.txt; ls -la v.mkv
ffprobe -v error -show_entries format=duration,start_time v.mkv
# Bild je Marke: das letzte bis dahin gesendete
while read n name t; do ffmpeg -v error -y -ss $((t+2)) -i v.mkv -frames:v 1 bild_${n}_$name.png </dev/null || ffmpeg -v error -y -sseof -1 -i v.mkv -update 1 bild_${n}_$name.png </dev/null; done < marken.txt
ls bild*; exit 0
