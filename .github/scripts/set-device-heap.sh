#!/bin/sh
# Gives apps on the connected emulator the Java memory a real phone gives them, if its image
# leaves the size out. Android then falls back to 16 MB for each app: the plain Android 10 image
# does, and Okapi's tests ran out of memory there. Android asks 192 MB or more of a phone with a
# screen this dense (Compatibility Definition Document, 3.7). Run it before anything is timed or
# tested, because it restarts Android's own processes. It needs an image that allows root. The sizes
# are those the Android 17 images set.
set -eu
heap() { adb shell getprop dalvik.vm.heapsize | tr -d '\r'; }
size=$(heap)
mb=${size%[mM]}
case $mb in '' | *[!0-9]*) mb=0 ;; esac
if [ "$mb" -ge 192 ]; then
  echo "Each app may use $size of Java memory."
  exit 0
fi
echo "The image gives each app ${size:-no set size, so 16 MB} of Java memory. Setting it."
adb root
sleep 3
adb wait-for-device
adb shell "setprop dalvik.vm.heapsize 576m; setprop dalvik.vm.heapgrowthlimit 192m; setprop sys.boot_completed 0; stop; start"
for i in $(seq 90); do
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break
  sleep 2
done
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "Android didn't start again" >&2; exit 1; }
# The tests run as they do on every other device, without root.
adb unroot
sleep 3
adb wait-for-device
[ "$(heap)" = 576m ] || { echo "The size didn't hold: $(heap)" >&2; exit 1; }
adb shell input keyevent 82
echo "Each app may use 192 MB of Java memory, and 576 MB with a large heap."
