# Security observations

What we saw Okapi and its engine do on a device, for the claims that no automated test can hold. Each entry gives the date, the build, the device and the method, so anyone can repeat it. Repeat an entry when GeckoView changes how it keys or stores the data the entry names ([engine-releases.md](engine-releases.md)).

## HSTS is kept for each Profile

- **Claim.** A site that asks to be reached only over HTTPS (HSTS) in one Profile is remembered for that Profile only. Another Profile can't read the mark (SPEC, "Profiles").
- **Seen.** 2026-12-24, emulator-5560 (Android 17, x86_64), debug build of `score/security` on GeckoView 162.
- **Method.** A temporary device test opened `https://github.com/` in a Tab of a Profile named `hsts-a`, waited 8 seconds, then read the engine's `SiteSecurityServiceState.bin` under the app's files folder.
- **Result.** The file held three HSTS entries, for `github.com`, `api.github.com` and `collector.github.com`. Each key ended in `^geckoViewUserContextId=gvctx6a726e792d70726f66696c652d687374732d61&partitionKey=%28https%2Cgithub.com%29`, which is Profile `hsts-a`'s session context. No entry lacked a context. The engine looks an entry up by the whole key, so a Profile with another context, such as `hsts-b` (`gvctx…2d62`), finds none of them.
- **Why no test.** GeckoView has no call that reads HSTS state. The tests that keep connections and HTTP sign-ins apart are `ProfileNetworkTest` ([SPEC](SPEC.md), "Profiles").

## Android 10 unlocks with the screen lock's own check

- **Claim.** On Android 10 without a fingerprint, face or iris sensor, Unlock asks for the screen lock's PIN, pattern or password. Only the right one opens a locked Profile or a locked web app window, and a wrong one or Back leaves it locked (SPEC, "Locks").
- **Seen.** 2026-12-25, emulator-5560 (`okapi-score-api29`, Android 10, x86_64), debug build of `score/proof4` on GeckoView 162.
- **Method.** Every emulator image has a fingerprint sensor, and the emulator has no switch to take it out, so `ScreenLockUnlockTest` tells the app it has none (`BiometricSensor.present`), the one place the code asks. Everything after that is Android's own: the test sets a PIN with `locksettings set-pin`, taps Unlock, and types into the PIN screen with `input text` and Enter. It clears the PIN again with `locksettings clear` and checks that `KeyguardManager.isDeviceSecure` is false, so no PIN stays behind.
- **Result.** Unlock opened Settings' `ConfirmLockPassword` screen. A wrong PIN kept that screen up. Back took two presses, the first putting the keyboard away, and left the Profile covered and locked. The right PIN closed the screen and showed the Profile's window. A web app of the locked Profile, opened from its Home Screen Shortcut, showed its own cover, loaded nothing behind a wrong PIN, and showed its page after the right one. `OK (2 tests)`.
- **Route.** `UnlockRouteTest` holds which check asks: the screen lock on Android 10 without a sensor or after a sensor error, Android's prompt otherwise, and nothing after the person backs out.

## A download that fills the storage says so

- **Claim.** When the device's storage fills during a download, its row says "Not enough storage" and its notification says the storage is full, not only "Download failed" (SPEC, "Downloads").
- **Seen.** 2026-12-26, emulator-5560 with Android 10 (`okapi-score-api29`) and with Android 17 (`JRNY_Pixel_7_API_37`), both x86_64, debug build of `score/proof4` on GeckoView 162.
- **Method.** `SystemDownloaderTest#aDownloadThatFillsTheStorageSaysSo` fills the storage with a file of its own (`posix_fallocate` in the app's files folder, on the same partition as the shared Downloads folder) until 16 MB are left, then downloads an endless body into MediaStore through the real `SystemDownloader`. It deletes both files at the end, so the storage is free again.
- **Result.** The write failed with an `ErrnoException(ENOSPC)` in its cause chain, the file's status was `Failed(NoSpace)`, and its notification read "… didn't download: the device's storage is full". The same on both versions: on Android 17 MediaStore writes through FUSE, and the errno still came through. `SystemDownloaderTest` passed whole on each.

## Removal checks

A test proves a protection only if it fails without it. Each row names the protection, what was taken out, and how the test failed. The protection was put back with `git checkout` and `git diff` showed nothing left.

| Protection | Taken out | Test and how it failed | Date |
| --- | --- | --- | --- |
| A page's `intent:` link with `file:` or `content:` data opens in no app (`AppLink.of`) | The check, by making its condition false | `AppLinkTest#anIntentForAFileOpensInNoApp`: the link was openable | 2026-12-24 |
| Each Profile has its own session context (`Tab`, `.contextId(profile.name)`) | One context for every Tab | `ProfileNetworkTest`: both Profiles came on the same connection, and the second Profile got no sign-in dialog because the engine sent the first Profile's sign-in | 2026-12-24 |
| A device takes nothing it hasn't seen that is no newer than the tombstones it let go (`SyncMerge`, `Ledger.forgotten`) | The check, made a no-op | `SyncMergeTest#anOlderCopyOfAFileBringsNoDeletedThingBack`: an old copy of a file put back after 90 days brought the deleted bookmark back | 2026-12-24 |
| A tombstone stays while another device's file holds the thing from before the delete (`SyncMerge`) | That condition, so every tombstone went after 90 days | `SyncMergeTest#aDeviceAwayForMonthsBringsNoDeletedThingBack` and `#aTombstoneStaysWhileAFileHoldsTheThingFromBefore`: the away device brought the bookmark back to every device | 2026-12-24 |
| Search suggestions go through the engine, so Secure DNS looks up the search engine (`HttpSearchSuggestions`) | The fetch through Android's `HttpURLConnection` put back | `SecureDnsTest#suggestionsLookUpTheSearchEngineThroughTheChosenResolver`: suggestions came with "Only use secure DNS" and a resolver that can't be reached | 2026-12-24 |
| A push sender's key must be a point on P-256 (`PushCrypto.publicKey`) | The curve check, made false | `PushCryptoTest#aSenderKeyOffTheCurveIsNoKey`: a point off the curve was taken as a key | 2026-12-24 |
| A site's notification on screen stops naming its site once its Profile's lock is turned on (`SiteNotifications.relabel`) | The call in `BrowserState.update` | `WebNotificationsTest#aNotificationOnScreenSaysNothingOfItsSiteOnceTheLockIsOn`: the notification still read "Lunch is ready" after 5 seconds | 2026-12-24 |
| A web app starts only on the origin of the page that named its manifest (`WebApp.of`) | The origin check on `start_url` | `WebAppTest#aStartOrScopeOnAnotherSiteIsNotTaken` and `#aManifestCantStartElsewhereOrHideAnotherSitesAddress`: a start on another site, on http and on another port was taken | 2026-12-24 |
| A locked Profile's Tab isn't made live behind its cover (`BrowserScreen`, `covering`) | The cover, by making its condition false | `LocksUiTest#anIncomingLinkToALockedProfileWaitsForTheUnlock`: "the locked Profile's Tab was made live". Before, the test only checked that no request reached the test server after a 2 second sleep, and that check still passed with the cover gone, since the engine may hold a first load for longer. The test failed later, at the Unlock button | 2026-12-26 |

## A Private Tab's site permissions never reach disk

- **Claim.** What a Private Tab lets a site do stays in memory (SPEC, "Fingerprinters and cryptominers").
- **Test.** `FingerprintersTest#aPrivateTabsExceptionNeverReachesDisk` lets a site load fingerprinters in a Private Tab and another site in the Profile's own Tab. It waits until the engine's `permissions.sqlite` or its write-ahead log names the Profile's site, then checks that neither names the Private Tab's.
- **Check of the test.** With the Private Tab made an ordinary Profile Tab, the test failed: "A Private Tab's exception was written to disk".
- **Other permissions.** The answers to camera, microphone and location asks go to Site settings, which a Private Tab never writes (`PageAsksUiTest#aPrivateTabOffersNoAlwaysAndKeepsNothing`), and Okapi sets the engine's own location answer back to "ask" at once. An embedded site's storage access, once the person allows it, is the one other permission the engine keeps. In a Private Tab the engine keeps it in memory, as it does every private permission. `PageAsksUiTest#aPrivateTabsStorageAccessNeverReachesDisk` allows one in a Private Tab and one in the Profile's own Tab, waits until `permissions.sqlite` or its write-ahead log names the Profile's site, and finds no trace of the Private Tab's.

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

## What the engine contacts on its daily timers and after a network change

- **Claim.** Besides its first start, the engine contacts only the hosts SPEC names ("What the engine contacts by itself"), and a network change makes it contact nothing new, since Okapi turns off its network checks.
- **Seen.** 2026-12-24, emulator-5560 (Android 17, x86_64), debug build of `chore/score-product-features` on GeckoView 162, with Safe Browsing on, as a fresh install leaves it.
- **Method.** A fresh install with a GeckoView debug configuration that made the engine's daily timers due at once: `app.update.lastUpdateTime.*` set to 1 for `services-settings-poll-changes`, `addon-background-update-timer`, `xpi-signature-verification`, `region-update-timer`, `glean-addons-daily` and `search-engine-update-timer`, with `app.update.timerFirstInterval` at 5 seconds and `app.update.timerMinimumDelay` at 5. Safe Browsing's lists were made due too (`urlclassifier.updateinterval` 60, both providers' `nextupdatetime` "1"). The engine logged every host lookup and request (`MOZ_LOG=nsHostResolver:3,nsHttp:1`). Okapi started with no page open. After 90 seconds Wi-Fi and mobile data were turned off, mobile data on again 20 seconds later and Wi-Fi 20 seconds after that, then the app was left idle for 200 more seconds, 6 minutes in all. `GeckoDebugConfig` confirmed in logcat that the engine read the settings.
- **Result.** Every request came in the first minute: Remote Settings (`firefox.settings.services.mozilla.com`, `firefox-settings-attachments.cdn.mozilla.net`, `content-signature-2.cdn.mozilla.net`), `safebrowsing.googleapis.com`, and uBlock Origin's filter lists (`ublockorigin.pages.dev`, `ublockorigin.github.io`, `cdn.jsdelivr.net`, `publicsuffix.org`, `pgl.yoyo.org`, `malware-filter.gitlab.io`, `filters.adtidy.org`). Remote Settings polled its changes twice, once at the start and once when its timer fired. No request went to `aus5.mozilla.org`, `services.addons.mozilla.org`, `location.services.mozilla.com`, `push.services.mozilla.com` or `firefox-portal-detection.com`. After the network change the engine closed its idle connections and made no lookup or request in the 3 minutes after Wi-Fi was back. The privacy policy and the website's privacy page name every host seen.
- **Limit.** Extension updates are Okapi's own daily check through GeckoView, not one of these timers, so this capture didn't make one due.
- **Requests, not only lookups.** The capture logged each request the engine sent with its headers (`nsHttp:1`), so a request over a connection already open, or to a host looked up through Secure DNS, shows too. Its `Host` headers name only the hosts above: `firefox-settings-attachments.cdn.mozilla.net` 61 times, `firefox.settings.services.mozilla.com` 16, `ublockorigin.pages.dev` 4, `ublockorigin.github.io` 3, `cdn.jsdelivr.net` and `content-signature-2.cdn.mozilla.net` 2 each, and `safebrowsing.googleapis.com`, `filters.adtidy.org`, `malware-filter.gitlab.io`, `pgl.yoyo.org` and `publicsuffix.org` once each. None of the requests carried a `Cookie` header.

## Google's own lists stop Google's test pages

- **Claim.** With Safe Browsing on, the engine fetches Google's lists and stops a page on them, not only the test addresses its built-in lists name, which `TabTest#safeBrowsingStopsAListedSiteAndOffLetsItThrough` uses (SPEC, "Error pages").
- **Seen.** 2026-12-25, emulator-5560 (Android 17, x86_64), debug build of `score/data2` on GeckoView 162, fresh install with Safe Browsing on.
- **Method.** The GeckoView debug configuration of the entry above made both list providers due at once, with `urlclassifier.updateinterval` at 60 seconds and requests logged (`nsHttp:1`). A temporary device test opened one Tab and loaded Google's test pages https://testsafebrowsing.appspot.com/s/phishing.html, `/s/malware.html` and `/s/unwanted.html` every 10 seconds for up to 5 minutes, and logged the Tab's error each time.
- **Result.** For the first 50 seconds each page loaded (`HTTP/2 200` from `testsafebrowsing.appspot.com`) with no error: the lists hadn't come yet, which is the control. The engine fetched from `safebrowsing.googleapis.com` at 41 and 46 seconds. From the load at 60 seconds on, all three pages showed the dangerous site page (`ErrorPages.Kind.Dangerous`).
- **Limit.** Downloaded files aren't checked: GeckoView turns off Safe Browsing's download check (`browser.safebrowsing.downloads.enabled`), as Firefox for Android does, since it sends each file's hash to Google. `EngineProtectionsTest` holds that default, and the Safe Browsing setting says so.

## A site that asks for a client certificate

- **Claim.** A site that asks for a certificate that identifies the person opens Android's own chooser for the Tab on screen, the site gets the certificate the person picks, the choice holds for the Profile's later loads, and a Private Tab is asked on its own, with the chooser not told the site, and asked again once its session ends (SPEC, "Client certificates").
- **Seen.** 2026-12-26, emulator-5560 (Android 17, x86_64), debug build of `score/pages4` on GeckoView 162, fresh install.
- **Method.** A test authority and a client certificate made with `openssl`, installed as a "VPN & app user certificate" from a PKCS#12 file through Settings. Android asked for no screen lock. A Python TLS server on the machine asked every connection for a certificate from that authority, optionally, and named the certificate it got in the page's title. `adb reverse` carried `localhost:8794` on the emulator to it; its own certificate was self-signed, so each store first went through the error page's "Details" and "Continue".
- **Result in Personal.** After Continue, Android's "Choose certificate" dialog opened over the Tab and said "The app has identified the requesting server as localhost". After Select the page read "client certificate: Okapi Test Person". Reload loaded it again with no chooser.
- **Result in a Private Tab.** The chooser opened again, though Personal had chosen, and its text named no server. After Deny the Tab showed the connection error, and Details and Reload reached the server no more. Once the Private Tab closed, a new Private Tab was asked again, and after Select its page read "client certificate: Okapi Test Person".
- **Cleanup.** The credential was uninstalled from Settings, "User credentials", which then said "No user credentials installed", and the file, the port reverse and the server were removed.
- **Limit.** A second normal Profile wasn't opened; the Private Tabs' store, a separate session context like another Profile's, stood for it. The test server's own address `10.0.2.2` didn't load in Okapi at all, so the check went through `localhost`.

