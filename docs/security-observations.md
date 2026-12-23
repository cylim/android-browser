# Security observations

What we saw Okapi and its engine do on a device, for the claims that no automated test can hold. Each entry gives the date, the build, the device and the method, so anyone can repeat it. Repeat an entry when GeckoView changes how it keys or stores the data the entry names ([engine-releases.md](engine-releases.md)).

## HSTS is kept for each Profile

- **Claim.** A site that asks to be reached only over HTTPS (HSTS) in one Profile is remembered for that Profile only. Another Profile can't read the mark (SPEC, "Profiles").
- **Seen.** 2026-12-24, emulator-5560 (Android 17, x86_64), debug build of `score/security` on GeckoView 162.
- **Method.** A temporary device test opened `https://github.com/` in a Tab of a Profile named `hsts-a`, waited 8 seconds, then read the engine's `SiteSecurityServiceState.bin` under the app's files folder.
- **Result.** The file held three HSTS entries, for `github.com`, `api.github.com` and `collector.github.com`. Each key ended in `^geckoViewUserContextId=gvctx6a726e792d70726f66696c652d687374732d61&partitionKey=%28https%2Cgithub.com%29`, which is Profile `hsts-a`'s session context. No entry lacked a context. The engine looks an entry up by the whole key, so a Profile with another context, such as `hsts-b` (`gvctx…2d62`), finds none of them.
- **Why no test.** GeckoView has no call that reads HSTS state. The tests that keep connections and HTTP sign-ins apart are `ProfileNetworkTest` ([SPEC](SPEC.md), "Profiles").

## Removal checks

A test proves a protection only if it fails without it. Each row names the protection, what was taken out, and how the test failed. The protection was put back with `git checkout` and `git diff` showed nothing left.

| Protection | Taken out | Test and how it failed | Date |
| --- | --- | --- | --- |
| A page's `intent:` link with `file:` or `content:` data opens in no app (`AppLink.of`) | The check, by making its condition false | `AppLinkTest#anIntentForAFileOpensInNoApp`: the link was openable | 2026-12-24 |
| Each Profile has its own session context (`Tab`, `.contextId(profile.name)`) | One context for every Tab | `ProfileNetworkTest`: both Profiles came on the same connection, and the second Profile got no sign-in dialog because the engine sent the first Profile's sign-in | 2026-12-24 |

## A Private Tab's site permissions never reach disk

- **Claim.** What a Private Tab lets a site do stays in memory (SPEC, "Fingerprinters and cryptominers").
- **Test.** `FingerprintersTest#aPrivateTabsExceptionNeverReachesDisk` lets a site load fingerprinters in a Private Tab and another site in the Profile's own Tab. It waits until the engine's `permissions.sqlite` or its write-ahead log names the Profile's site, then checks that neither names the Private Tab's.
- **Check of the test.** With the Private Tab made an ordinary Profile Tab, the test failed: "A Private Tab's exception was written to disk".
- **Other permissions.** The answers to camera, microphone and location asks go to Site settings, which a Private Tab never writes (`PageAsksUiTest#aPrivateTabOffersNoAlwaysAndKeepsNothing`), and Okapi sets the engine's own location answer back to "ask" at once. An embedded site's storage access, once the person allows it, is the one other permission the engine keeps. In a Private Tab the engine keeps it in memory, as it does every private permission, but no test checks that one.

## Android's backup takes nothing from Okapi

- **Claim.** Okapi's data never goes to Android's cloud backup or a device-to-device transfer (`allowBackup="false"`, and `data_extraction_rules.xml` excludes every domain).
- **Seen.** 2026-12-24, emulator-5560, debug build of `score/security`.
- **Method.** With Android's backup turned on for the check and the local transport chosen, `adb shell bmgr backupnow app.jrny.browser`. The emulator's backup was turned off again and its transport set back afterwards.
- **Result.** `Package app.jrny.browser with result: Backup is not allowed`. `dumpsys package` lists no `ALLOW_BACKUP` flag for the app.

## What the engine contacts with Safe Browsing off

- **Claim.** With Safe Browsing off, the engine stops asking Google for its lists (SPEC, "What the engine contacts by itself"). Mozilla's own lists and Remote Settings go on.
- **Seen.** 2026-12-24, emulator-5560, debug build of `score/security` on GeckoView 162.
- **Method.** An hour of watching was planned, because the lists update on the engine's own timers. Instead, a GeckoView debug configuration (`/data/local/tmp/app.jrny.browser-geckoview-config.yaml`, read only by a debuggable app named with `am set-debug-app`) set `urlclassifier.updateinterval` to 60 seconds and made both list providers due at once (`browser.safebrowsing.provider.google4.nextupdatetime` and `.mozilla.nextupdatetime` set to `"1"`). It also logged every host lookup (`MOZ_LOG=nsHostResolver:3`). A temporary device test, on a fresh install, set Safe Browsing on or off and let the engine save it, then in a second start opened one Tab and waited 4 minutes. The host lookups of the app's process were read from logcat.
- **Result with Safe Browsing on (the control).** `safebrowsing.googleapis.com` was looked up 33 seconds after the start, along with Remote Settings (`firefox.settings.services.mozilla.com`, `firefox-settings-attachments.cdn.mozilla.net`, `content-signature-2.cdn.mozilla.net`) and uBlock Origin's filter-list hosts.
- **Result with Safe Browsing off.** The same hosts, except `safebrowsing.googleapis.com`, which wasn't looked up in the 4 minutes.
- **Limit.** The shorter interval stands for the hour. A Google update that the engine schedules only on the server's own longer wait isn't covered.
