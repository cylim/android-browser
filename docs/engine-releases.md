# Take a GeckoView or uBlock Origin release

Okapi ships its own engine, so a security fix in GeckoView reaches people only when Okapi releases a build with it ([ADR 0006](adr/0006-geckoview-as-engine.md)). Follow these steps when Dependabot opens a GeckoView pull request, or when the **Engine releases** workflow opens the issue "Okapi ships an outdated engine or content blocker".

The target is a release within 7 days of a GeckoView release, and within 2 days when Mozilla says that attackers already use one of the holes it fixes. The daily check measures the latest published release, not main: its issue stays open until a release ships the newest versions. It says how many days the newer GeckoView has been out and lists Mozilla's advisories announced after the shipped engine was built, with their impact. When one says the hole is exploited in the wild, the issue's title says the 2-day target applies.

1. Read [Mozilla's security advisories](https://www.mozilla.org/security/advisories/) for the new Firefox version. GeckoView's Maven version, such as `162.0.20261218144139`, gives only the major version and the build ID. The Firefox version, such as `162.0.2`, is `org.mozilla.geckoview.BuildConfig.MOZ_APP_VERSION` in the new AAR, and Okapi's Settings → About shows it. Advisories name dot releases, such as "Firefox 162.0.1", so read each one up to that version. Note the highest severity.
2. Change the version:
   - GeckoView: `geckoview` in `android/gradle/libs.versions.toml`.
   - uBlock Origin: `ublockVersion` and `ublockSha256` in `android/app/build.gradle.kts`. The hash of `uBlock0_<version>.firefox.signed.xpi` is on its GitHub release page.
3. Write the dependency hashes again. A Dependabot pull request needs this step too, because Dependabot doesn't change them:

   ```sh
   android/update-verification.sh
   ```

4. Read the diff of `android/gradle/verification-metadata.xml`. Only artifacts that belong to the update may change.
   Copy Firefox's form field rules from the new AAR. Take `assets/omni.ja` out of the AAR and unzip it into an empty folder, then run `node .github/scripts/form-heuristics.mjs <folder> <major version>` and read the diff of `android/app/src/main/assets/okapi/heuristics/rules.js`. Raise the built-in extension's `version` in both of its `manifest.json` files when it changed, so the engine takes it.
   Bring the EasyList Cookie List's site rules up to date: download `easylist_cookie_specific_hide.txt` and `easylist_cookie_international_specific_hide.txt` from https://github.com/easylist/easylist at its newest commit into an empty folder, as the script's header says, run `node .github/scripts/cookie-notice-sites.mjs <folder> <commit>`, write the commit and its date in SPEC ("Cookie notices") and raise the extension's `version` the same way.
5. Build, and run the device tests on the phone and the tablet ([CONTRIBUTING.md](../CONTRIBUTING.md)).
   `NetworkProtectionsTest`, `FingerprintersTest` and `EngineProtectionsTest` fail when an engine default Okapi relies on changes. `ProcessIsolationTest` fails when pages of two Profiles, two sites or a Private Tab share a page process, or a page process runs as the app ([ADR 0019](adr/0019-site-isolation-in-isolated-processes.md)). Also open https://tls-ech.dev in Okapi: it must say "You are using ECH" (last seen 2026-12-23, GeckoView 162). On a fresh install, once Safe Browsing's lists have come, Google's test pages https://testsafebrowsing.appspot.com/s/phishing.html, `/s/malware.html` and `/s/unwanted.html` must each show the dangerous site page (last seen 2026-12-25, GeckoView 162; see docs/security-observations.md).
6. Merge, then publish a release. Name the GeckoView and Firefox versions and the advisories it fixes in the release notes and in [CHANGELOG.md](../CHANGELOG.md). Write GeckoView with its Maven version, such as `GeckoView 162.0.20261218144139`: "Check for new versions" reads that build ID to say that a release has a newer engine ([ADR 0016](adr/0016-check-for-new-versions-on-request.md)). The tag is `v` and three numbers, such as `v0.2.0`, or the check reads nothing. The release notes start with a "Security" heading (see SECURITY.md, "How fixes are announced").
