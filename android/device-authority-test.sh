#!/bin/bash
# Runs the tests that need a certificate authority installed on the device, as a person, their work
# or their school installs one in Android's settings (CertificatesTest, SiteSecurityUiTest). It
# makes an authority and a certificate it signs for 127.0.0.1 with openssl, for this run only, puts
# the authority where Android's settings put one, runs the tests with the debug and test APKs
# already built, and removes the authority again. No key is kept anywhere.
# It needs an emulator image that allows adb root, such as Android 12's "Google APIs" one; the
# Play Store images refuse it. Usage: ./device-authority-test.sh <serial>
set -euo pipefail
serial=${1:?usage: $0 <serial>}
adb="${ADB:-adb} -s $serial"
apk="$(dirname "$0")/app/build/outputs/apk"
runner=app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
tests=app.jrny.browser.tab.CertificatesTest#aSiteAnAuthorityOnTheDeviceVouchesForLoadsOnlyWithTheSetting,app.jrny.browser.ui.SiteSecurityUiTest#theSheetNamesAnAuthorityInstalledOnTheDevice
keys=$(mktemp -d)
installed=

cleanup() {
  [ -n "$installed" ] && $adb shell rm -f "$installed" || true
  $adb unroot >/dev/null 2>&1 || true
  rm -rf "$keys"
}
trap cleanup EXIT

openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 -subj "/O=Okapi Test Authority/CN=Okapi Test Root" \
  -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign -keyout "$keys/root.key" -out "$keys/root.pem" 2>/dev/null
openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj "/CN=127.0.0.1" -keyout "$keys/site.key" -out "$keys/site.csr" 2>/dev/null
printf 'subjectAltName=IP:127.0.0.1,DNS:localhost\nbasicConstraints=CA:FALSE\nextendedKeyUsage=serverAuth\n' > "$keys/site.ext"
openssl x509 -req -in "$keys/site.csr" -CA "$keys/root.pem" -CAkey "$keys/root.key" -CAcreateserial -days 2 -extfile "$keys/site.ext" -out "$keys/site.pem" 2>/dev/null
der() { openssl "$@" -outform DER | base64 -w0; }
root=$(der x509 -in "$keys/root.pem")
site=$(der x509 -in "$keys/site.pem")
siteKey=$(der pkcs8 -topk8 -nocrypt -in "$keys/site.key")

$adb root >/dev/null
$adb wait-for-device
[ "$($adb shell id -u | tr -d '\r')" = 0 ] || { echo "This image doesn't allow adb root"; exit 1; }
# Android keeps an authority the person installs under the old subject hash, owned by system.
installed=/data/misc/user/0/cacerts-added/$(openssl x509 -subject_hash_old -noout -in "$keys/root.pem").0
$adb shell mkdir -p /data/misc/user/0/cacerts-added
$adb push "$keys/root.pem" "$installed" >/dev/null
$adb shell "chown system:system $installed && chmod 644 $installed"

$adb uninstall app.jrny.browser >/dev/null 2>&1 || true
$adb uninstall app.jrny.browser.test >/dev/null 2>&1 || true
$adb install -r -g "$apk/debug/app-debug.apk" >/dev/null
$adb install -r -t "$apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null

out=$($adb shell am instrument -w -e okapiRoot "$root" -e okapiSite "$site" -e okapiSiteKey "$siteKey" -e class "$tests" $runner)
echo "$out"
# The tests fail, not skip, once they are given an authority (DeviceAuthority.assumeInstalled).
grep -q '^OK (2 tests)' <<<"$out"
