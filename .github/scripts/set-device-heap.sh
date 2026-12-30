#!/bin/sh
# Gives apps on the connected emulator the Java memory a real phone gives them, if its image
# leaves the limit for each app out. The plain Android 10 image does. The emulator tells it one
# size while Android starts, and Android's app process often starts first: every app then gets
# 16 MB until Android starts again, and Okapi's tests ran out of memory. So on such an image this
# sets both sizes and starts Android's own processes again. Run it before anything is timed or
# tested. It needs an image that allows root. The sizes are those the Android 17 images set.
set -eu
prop() { adb shell getprop "$1" | tr -d '\r'; }
limit=$(prop dalvik.vm.heapgrowthlimit)
if [ -n "$limit" ]; then
  echo "The image gives each app $limit of Java memory."
  exit 0
fi
echo "The image sets no Java memory limit for apps. Setting it."
adb root
sleep 3
adb wait-for-device
adb shell "setprop dalvik.vm.heapsize 576m; setprop dalvik.vm.heapgrowthlimit 192m; setprop sys.boot_completed 0; stop; start"
for i in $(seq 90); do
  [ "$(prop sys.boot_completed)" = 1 ] && break
  sleep 2
done
[ "$(prop sys.boot_completed)" = 1 ] || { echo "Android didn't start again" >&2; exit 1; }
# The tests run as they do on every other device, without root.
adb unroot
sleep 3
adb wait-for-device
adb shell input keyevent 82
# What the app process was started with, not only what was asked for.
adb logcat -d -s zygote:I zygote64:I | grep -q -- '-XX:HeapGrowthLimit=192m' || { echo "Android started again without the limit" >&2; exit 1; }
echo "Each app may use 192 MB of Java memory, and 576 MB with a large heap."
