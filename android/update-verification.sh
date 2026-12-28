#!/bin/sh
# Writes gradle/verification-metadata.xml again: the publisher's PGP key of every dependency and
# plugin the build may use, for both ABIs, and the SHA-256 of each artifact that isn't signed or
# whose key no key server has. The keys go to gradle/verification-keyring.keys, so a build checks
# signatures without asking a key server. Run it after any version change, then read the diff:
# only the artifacts you meant to change, and only their publishers' keys, may appear in it.
set -eu
cd "$(dirname "$0")"
rm -f gradle/verification-metadata.xml gradle/verification-keyring.keys gradle/verification-keyring.gpg
for abi in x86_64 arm64-v8a; do
  ./gradlew --write-verification-metadata pgp,sha256 --export-keys --no-configuration-cache -PgeckoAbi=$abi \
    assembleDebug assembleDebugAndroidTest assembleRelease lintDebug lintRelease testDebugUnitTest
done
# CI's unit test coverage report (-Pcoverage) also needs JaCoCo.
./gradlew --write-verification-metadata pgp,sha256 --export-keys --no-configuration-cache -Pcoverage testDebugUnitTest createDebugUnitTestCoverageReport
# Builds read the keys from the keyring above, never from a key server.
sed -i 's|<verify-signatures>true</verify-signatures>|<verify-signatures>true</verify-signatures>\n      <key-servers enabled="false"/>|' gradle/verification-metadata.xml
# Builds read the keys from the ASCII keyring alone.
rm -f gradle/verification-keyring.gpg
