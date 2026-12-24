#!/bin/sh
# Writes gradle/verification-metadata.xml again: the SHA-256 of every dependency and plugin the
# build may use, for both ABIs. Run it after any version change, then read the diff: only the
# artifacts you meant to change may appear in it.
set -eu
cd "$(dirname "$0")"
rm -f gradle/verification-metadata.xml
for abi in x86_64 arm64-v8a; do
  ./gradlew --write-verification-metadata sha256 --no-configuration-cache -PgeckoAbi=$abi \
    assembleDebug assembleDebugAndroidTest assembleRelease lintDebug lintRelease testDebugUnitTest
done
# CI's unit test coverage report (-Pcoverage) also needs JaCoCo.
./gradlew --write-verification-metadata sha256 --no-configuration-cache -Pcoverage testDebugUnitTest createDebugUnitTestCoverageReport
