#!/bin/sh
# Installs the debug app and its tests on the connected device and runs one shard of the device
# tests: the runner gives each test method to one of <shards> shards by its name, so the shards
# together run each test once. Prints each failure, and fails unless the runner says "OK (".
# Usage: run-device-shard.sh <app apk> <test apk> <shards> <index> <output file>
set -eu
app=$1
tests=$2
shards=$3
index=$4
out=$5
adb install -r -g "$app" >/dev/null
adb install -r -t "$tests" >/dev/null
# "am instrument" ends with 0 whatever the tests did, so the result is read from what it prints.
# A test that hangs fails after 5 minutes, and the shard goes on with the next one.
adb shell am instrument -w -e numShards "$shards" -e shardIndex "$index" -e timeout_msec 300000 \
  app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' > "$out" || true
tail -n 3 "$out"
if ! grep -q '^OK (' "$out"; then
  echo "Shard $index of $shards failed:" >&2
  grep -A 12 -E '^[0-9]+\) |INSTRUMENTATION_|Process crashed' "$out" >&2 || cat "$out" >&2
  exit 1
fi
