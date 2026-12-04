#!/usr/bin/env bash
# temporary: does Android load Tor from the data folder of the app?
set -x
adb root; sleep 3; adb wait-for-device
adb install -r app-debug.apk || exit 1
adb shell am start -W -n com.shield.app/.MainActivity
sleep 5
D=/data/data/com.shield.app/no_backup/tor
U=$(adb shell stat -c %u /data/data/com.shield.app | tr -d '\r')
adb shell mkdir -p $D
adb push x/jni/x86_64/libtor.so $D/libtor.so
adb shell "chown -R $U:$U /data/data/com.shield.app/no_backup; chmod 700 $D; chmod 400 $D/libtor.so; restorecon -R /data/data/com.shield.app/no_backup; ls -lZ $D"
adb shell am start-service -n com.shield.app/org.torproject.jni.TorService
for i in $(seq 60); do adb shell cat $D/log | grep -q "Bootstrapped 100%" && break; sleep 3; done
adb shell cat $D/log
adb logcat -d | grep -iE "ShieldTor|avc.*tor|linker.*tor|dlopen|UnsatisfiedLink" | tail -30
P=$(adb shell cat $D/log | sed -n 's/.*listening on port \([0-9]*\).*/\1/p' | tail -1)
adb forward tcp:9999 tcp:$P
curl -s --max-time 60 --socks5-hostname 127.0.0.1:9999 https://check.torproject.org/api/ip | sed 's/"IP":"[^"]*"/"IP":"(hidden)"/' | tee r
grep -q '"IsTor":true' r && echo "SPIKE OK api $(adb shell getprop ro.build.version.sdk)"
