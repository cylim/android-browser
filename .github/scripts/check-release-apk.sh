#!/bin/sh
# Checks a release APK for what only the R8 build can get wrong (SPEC, "Data protection"):
# no debug or verbose log call is left, GeckoView's included, since those carry page addresses;
# and the APK isn't debuggable and holds nothing of the debug build's test bridge.
# Usage: check-release-apk.sh <apk> <build-tools folder>
set -eu
apk=$1
tools=$2
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

unzip -q "$apk" 'classes*.dex' -d "$work"
for dex in "$work"/classes*.dex; do
  "$tools/dexdump" -d "$dex"
done > "$work/code.txt"
# The same listing must show the calls that stay, or an unreadable file would pass.
grep -q 'Landroid/util/Log;\.[ew]:' "$work/code.txt" || { echo "No log calls found at all: the check can't read this APK" >&2; exit 1; }
if grep -m 5 'Landroid/util/Log;\.[dv]:' "$work/code.txt"; then
  echo "The release build still writes debug or verbose logs" >&2
  exit 1
fi
if "$tools/aapt2" dump badging "$apk" | grep -q application-debuggable; then
  echo "The release build is debuggable" >&2
  exit 1
fi
if unzip -l "$apk" | grep -q 'assets/okapi/test\.js'; then
  echo "The release build holds the debug build's test script" >&2
  exit 1
fi
echo "Release APK checks passed"
