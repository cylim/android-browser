#!/bin/sh
# Checks which build an APK is (ADR 0020): the GitHub build asks for REQUEST_INSTALL_PACKAGES and
# holds the code that writes an installer session; the Google Play build (-PplayStore) has neither.
# The session's class is Android's, so R8 keeps its name in the code that calls it.
# Usage: check-apk-installer.sh <apk> <build-tools folder> github|play
set -eu
apk=$1
tools=$2
build=$3
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

"$tools/aapt2" dump permissions "$apk" > "$work/permissions.txt"
grep -q 'android.permission.INTERNET' "$work/permissions.txt" || { echo "No permissions found at all: the check can't read this APK" >&2; exit 1; }
unzip -q "$apk" 'classes*.dex' -d "$work"
for dex in "$work"/classes*.dex; do
  "$tools/dexdump" -d "$dex"
done > "$work/code.txt"

asks=no; grep -q 'android.permission.REQUEST_INSTALL_PACKAGES' "$work/permissions.txt" && asks=yes
installs=no; grep -q 'Landroid/content/pm/PackageInstaller\$Session;' "$work/code.txt" && installs=yes
case "$build" in
  github) want=yes ;;
  play) want=no ;;
  *) echo "Name the build: github or play" >&2; exit 1 ;;
esac
if [ "$asks" != "$want" ] || [ "$installs" != "$want" ]; then
  echo "The $build build should have the installer: $want. It asks for REQUEST_INSTALL_PACKAGES: $asks. It writes installer sessions: $installs." >&2
  exit 1
fi
echo "The $build build's installer checks passed (installer: $want)"
