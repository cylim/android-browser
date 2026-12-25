#!/bin/sh
# Checks a release APK for what only the R8 build can get wrong (SPEC, "Data protection"):
# no debug or verbose log call is left, GeckoView's included, since those carry page addresses;
# the APK isn't debuggable and holds nothing of the debug build's test bridge; and it is no larger
# than its budget.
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
# The arm64 APK was 105,045,705 bytes on 2026-12-25 (GeckoView 162), and the engine's libxul.so
# is 66 MB of that. The budget is that size plus 5%: an engine update or a new asset that adds
# more fails here, and the budget is raised only with a reason in the pull request.
size=$(wc -c < "$apk")
budget=110300000
if [ "$size" -gt "$budget" ]; then
  echo "The release APK is $size bytes, over its budget of $budget" >&2
  exit 1
fi
echo "Release APK checks passed ($size bytes of $budget)"
