#!/bin/sh
# Installs the debug app and its tests on the connected device and runs one shard of the device
# tests: the runner gives each test method to one of <shards> shards by its name, so the shards
# together run each test once. Prints each failure, and fails unless the runner says "OK (". Then
# it also keeps the device's log, as device-log.txt.
# Usage: run-device-shard.sh <app apk> <test apk> <shards> <index> <output file>
set -eu
app=$1
tests=$2
shards=$3
index=$4
out=$5
adb logcat -G 16M || true
# With window animations off, Android 10 divides by their length, which is 0, as it moves a window,
# such as a dialog that makes room for the keyboard. On x86 the place it gets overflows, and the
# screen's compositor ends with every app. So there the animations stay on, a few milliseconds long.
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 29 ]; then
  adb shell settings put global window_animation_scale 0.02
fi
adb install -r -g "$app" >/dev/null
adb install -r -t "$tests" >/dev/null
# The workflow turns "isn't responding" messages off, but one can come while Android still starts,
# just before that. It stays over the app and keeps the focus, and most tests then fail.
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
# "am instrument" ends with 0 whatever the tests did, so the result is read from what it prints.
# A test that hangs fails after 5 minutes, and the shard goes on with the next one.
adb shell am instrument -w -e numShards "$shards" -e shardIndex "$index" -e timeout_msec 300000 \
  app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' > "$out" || true
tail -n 3 "$out"
if ! grep -q '^OK (' "$out"; then
  adb logcat -d -v time > device-log.txt || true
  echo "Shard $index of $shards failed:" >&2
  grep -A 12 -E '^[0-9]+\) |INSTRUMENTATION_|Process crashed' "$out" >&2 || cat "$out" >&2
  exit 1
fi
