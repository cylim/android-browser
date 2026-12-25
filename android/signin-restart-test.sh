#!/bin/bash
# Checks that Profiles stay signed in after Android ends the app (RestartSignInTest). It installs
# the debug and test APKs already built, signs in in one run of the instrumentation and checks in a
# second, with the app's data kept between them. The app's process ends with the first run.
# Usage: ./signin-restart-test.sh <serial>
set -euo pipefail
serial=${1:?usage: $0 <serial>}
adb="adb -s $serial"
apk="$(dirname "$0")/app/build/outputs/apk"
runner=app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
test=app.jrny.browser.signin.RestartSignInTest
# run-as runs a binary, so ls, not the shell's test, which Android 10 lacks as one.
notes=files/signin-restart/notes.txt

$adb uninstall app.jrny.browser >/dev/null 2>&1 || true
$adb uninstall app.jrny.browser.test >/dev/null 2>&1 || true
$adb install -r -g "$apk/debug/app-debug.apk" >/dev/null
$adb install -r -t "$apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null

run() {
  local out
  out=$($adb shell am instrument -w -e signinRestart true -e class "$test#$1" $runner)
  echo "$out"
  grep -q '^OK (1 test)' <<<"$out"
}

run signInBeforeTheAppEnds
$adb shell run-as app.jrny.browser ls $notes >/dev/null 2>&1 || { echo "The first run left no notes"; exit 1; }
sleep 2
if $adb shell pidof app.jrny.browser >/dev/null; then echo "The app is still running"; exit 1; fi
echo "The app's process has ended."
run stillSignedInAfterTheAppEnds
# The second run deletes the notes once it has checked: a skipped run leaves them.
if $adb shell run-as app.jrny.browser ls $notes >/dev/null 2>&1; then echo "The check was skipped"; exit 1; fi
echo "Signed in after the app ended: checked."
