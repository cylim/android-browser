#!/bin/sh
# Times Okapi's cold start on the connected device, the engine's own start included, and fails
# when the median of five starts is over the budget (SPEC, "Platform").
# Usage: check-cold-start.sh <apk> <budget in ms>
# The first start after the install makes the first Profile and the engine's profile folder, so
# it is left out. Each timed start stops the app first (am start -S), and Android reports the
# time from the launch to the window's first frame (TotalTime).
set -eu
apk=$1
budget=$2
package=app.jrny.browser
adb install -r -g "$apk" >/dev/null
adb shell am start -W -S -n "$package/.MainActivity" >/dev/null
sleep 10
times=""
for i in 1 2 3 4 5; do
  sleep 3
  t=$(adb shell am start -W -S -n "$package/.MainActivity" | tr -d '\r' | sed -n 's/^TotalTime: //p')
  [ -n "$t" ] || { echo "Android gave no start time" >&2; exit 1; }
  times="$times $t"
done
adb shell am force-stop "$package"
median=$(printf '%s\n' $times | sort -n | sed -n 3p)
echo "Cold starts (ms):$times. Median $median ms, budget $budget ms."
if [ "$median" -gt "$budget" ]; then
  echo "The cold start is over its budget" >&2
  exit 1
fi
