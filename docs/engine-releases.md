# Take a GeckoView or uBlock Origin release

Okapi ships its own engine, so a security fix in GeckoView reaches people only when Okapi releases a build with it ([ADR 0006](adr/0006-geckoview-as-engine.md)). Follow these steps when Dependabot opens a GeckoView pull request, or when the **Engine releases** workflow opens the issue "Okapi ships an outdated engine or content blocker".

The target is a release within 7 days of a GeckoView release, and within 2 days when Mozilla says that attackers already use one of the holes it fixes.

1. Read [Mozilla's security advisories](https://www.mozilla.org/security/advisories/) for the new Firefox version. GeckoView has the same version number. Note the highest severity.
2. Change the version:
   - GeckoView: `geckoview` in `android/gradle/libs.versions.toml`.
   - uBlock Origin: `ublockVersion` and `ublockSha256` in `android/app/build.gradle.kts`. The hash of `uBlock0_<version>.firefox.signed.xpi` is on its GitHub release page.
3. Write the dependency hashes again. A Dependabot pull request needs this step too, because Dependabot doesn't change them:

   ```sh
   android/update-verification.sh
   ```

4. Read the diff of `android/gradle/verification-metadata.xml`. Only artifacts that belong to the update may change.
5. Build, and run the device tests on the phone and the tablet ([CONTRIBUTING.md](../CONTRIBUTING.md)).
   `NetworkProtectionsTest` and `FingerprintersTest` fail when an engine default Okapi relies on changes. Also open https://tls-ech.dev in Okapi: it must say "You are using ECH" (last seen 2026-12-23, GeckoView 162).
6. Merge, then publish a release. Name the GeckoView version and the advisories it fixes in the release notes and in [CHANGELOG.md](../CHANGELOG.md).
