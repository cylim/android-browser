# Google Play Data safety answers

This page answers the Data safety form in Play Console (**Policy** → **App content** → **Data safety**) for Okapi, a browser by JRNY (`app.jrny.browser`), one question at a time. Each answer gives the reason and the code or spec that supports it. The public policy is [privacy-policy.md](privacy-policy.md), published as [website/public/privacy.html](../../website/public/privacy.html). Keep the three in step.

Status: not submitted. [ROADMAP.md](../ROADMAP.md) puts the Google Play release after the first public release. The answers describe the code on 2026-12-23: GeckoView 162 as the engine ([ADR 0006](../adr/0006-geckoview-as-engine.md)), uBlock Origin installed by default ([ADR 0008](../adr/0008-ublock-origin-as-content-blocker.md)), extensions people add ([ADR 0009](../adr/0009-people-install-extensions.md)) and downloads written by the app itself.

## How to read this page

- **Answer** is what to select in Play Console.
- **Confidence** comes from Google's help pages: *verified* means a page says it, *likely* means it follows from a page's definitions, and *uncertain* means Google's pages don't settle it. Confirm every *uncertain* answer in Play Console before you submit, and record what you decided here.
- `TODO(owner)` marks a decision only the owner can make.
- Code is cited by file and function, not by line, because lines move.

## Before you submit

### 1. Publish the policy and fill in its placeholders

- The Pages workflow publishes `website/public/privacy.html` at `https://cy.my/android-browser/privacy.html` until the site has its own domain. Enter that address in **App content** → **Privacy policy**. Settings → About in the app links to the same address (`ui/AboutSection.kt`).
- TODO(owner): add the developer name, exactly as Google Play shows it, to both copies of the policy. Play requires the policy to name the entity on the store listing. Both copies mark the place with `TODO(owner)`.
- Before you enter the address, `grep -n "TODO(owner)" docs/playstore/privacy-policy.md website/public/privacy.html` must print nothing.

### 2. Check the final build's merged manifest

The debug build's merged manifest on 2026-12-29 (`android/app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml`) asks for:

- `INTERNET`, and `ACCESS_NETWORK_STATE` and `WAKE_LOCK`, which GeckoView's own manifest adds
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` and `POST_NOTIFICATIONS`, for downloads that go on after the person leaves the app (`download/DownloadService.kt`). `POST_NOTIFICATIONS` also shows the notifications of sites the person allowed, while one of their pages is open or, with push on, from a push (`notify/SiteNotifications.kt`). Okapi itself contacts no push server
- `RUN_USER_INITIATED_JOBS`, which runs downloads from Android 14 in a user-initiated data transfer job in place of that service (`DownloadJob` in `download/DownloadGuard.kt`)
- `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, for the media notification and lock screen controls while a page plays sound or video (`media/MediaPlaybackService.kt`)
- `USE_BIOMETRIC`, for the Profile and Private Tab locks (`ui/Unlock.kt`)
- `ACCESS_LOCAL_NETWORK`, which Android 17 and later asks the person for the first time they open a device on their own network, such as a router or a printer, by its address (`tab/LocalNetwork.kt`). Pages still can't reach these devices
- `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION`, which a page gets only after the person allows it (SPEC, "Site permissions and Site settings"). The QR code scanner in the address field also asks for `CAMERA` when it opens (`scan/ScanActivity.kt`)
- `app.jrny.browser.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which AndroidX adds

The GitHub build also asks for `REQUEST_INSTALL_PACKAGES`, for "Install new versions" (`update/SelfUpdater.kt`, [ADR 0020](../adr/0020-install-new-versions-from-github.md)). The Play bundle is built with `-PplayStore`, which leaves out that permission and the installer's code, and CI's `check-apk-installer.sh` checks both builds. Its download sends GitHub nothing but the request for the file, and it collects and shares nothing, so no answer below changes.

It has no `com.google.android.gms.permission.AD_ID`. Check the merged manifest of the bundle you upload again, because a new dependency can add permissions. The `dataSync` and `mediaPlayback` foreground services also need Play Console's foreground service declaration (**App content** → **Foreground service permissions**), with a short video of a download going on after the person leaves the app, and one of a page's video playing on with the screen off.

## Decisions for the owner

These change answers below. Record each decision here when you make it.

- **D1. Search suggestions.** TODO(owner): declare them (recommended) or claim an exemption. See [In-app search history](#in-app-search-history).
- **D2. The engine's own traffic.** TODO(owner): confirm that Safe Browsing and the engine's own security updates stay out of the form. See [Web browsing history](#web-browsing-history) and [the engine's own traffic](#the-engines-own-traffic).
- **D3. Disclosure for suggestions.** Search suggestions are on by default (`settings/Settings.kt`, `suggestions = true`). Settings explains them, but only in Settings. Google's Prominent Disclosure rule asks for an in-app notice during normal use when data handling may surprise people. TODO(owner): decide whether to add a first-run notice or turn suggestions off by default. Google's pages don't settle whether the rule applies here (confidence: uncertain).

Source for D3: <https://support.google.com/googleplay/android-developer/answer/9888076>

## Step 1: Overview

Nothing to answer. The form covers every version and every region of `app.jrny.browser`. You can export the answers as CSV and import them again.

## Step 2: Data collection and security

### Does your app collect or share any of the required user data types?

| | |
| --- | --- |
| Answer | **Yes**, if D1 is "declare" (recommended): only **App activity → In-app search history**. **No**, if D1 is "exempt". |
| Why | Google defines "collect" as sending data off the device from the app, to the developer or to a third party. Search suggestions are the only data Okapi's own code sends off the device that the open-web exemption doesn't clearly cover. Everything else stays on the device, or is the open web the person browses in the engine. |
| Evidence | `settings/Suggestions.kt` (`HttpSearchSuggestions`), `BrowserState.suggest`, and the [data types table](#step-3-data-types) |
| Confidence | Uncertain, because of D1 and D2 |

If the answer is No, Play Console skips the next two questions.

### Is all of the user data collected by your app encrypted in transit?

| | |
| --- | --- |
| Answer | **Yes** |
| Why | The only declared data, suggestion requests, goes over HTTPS to the seven built-in engines: `suggestqueries.google.com`, `api.bing.com`, `duckduckgo.com/ac/`, `search.brave.com/api/suggest`, `www.startpage.com/osuggestions`, `ac.ecosia.org` and `api.qwant.com/api/suggest`. A search engine the person gives by its address gets no suggestion requests. The request doesn't follow redirects, so a redirect can't downgrade it to `http`. |
| Evidence | `settings/Settings.kt` (`SearchEngine.suggestTemplate`), `settings/Suggestions.kt` (`instanceFollowRedirects = false`) |
| Confidence | Verified for the code. Google: the answer must cover all collected data, including SDK traffic. |

### Do you provide a way for users to request that their data is deleted?

| | |
| --- | --- |
| Answer | **No** |
| Why | Okapi has no server and receives nothing, so there is nothing for anyone to ask us to delete. Suggestion requests go to the search engine, which keeps them under its own policy. Okapi can't delete them there. Don't claim the deletion badge. On-device deletion (clear history, delete a Profile, uninstall) is described in the privacy policy, not here. |
| Evidence | No server or account in the code. [ADR 0002](../adr/0002-no-proprietary-dependencies-or-telemetry.md). [SPEC.md](../SPEC.md), "Profiles" and "Browsing features". |
| Confidence | Likely. TODO(owner): confirm the answer options in Play Console. |

### Account creation and deletion

| | |
| --- | --- |
| Answer | The app doesn't let users create an account. No deletion web link is needed. |
| Why | There is no JRNY account. A Profile is a local browsing identity, not an account, and an Account in [GLOSSARY.md](../../GLOSSARY.md) is a sign-in on some other website. Google requires an in-app deletion path and a web link only from apps that allow account creation. |
| Evidence | [GLOSSARY.md](../../GLOSSARY.md), "Profile" and "Account". The manifest has no sign-in component. |
| Confidence | Verified for the rule. TODO(owner): confirm the question's wording in Play Console. |

Source: <https://support.google.com/googleplay/android-developer/answer/13327111>

### Independent security review (optional)

Answer **No**, or leave it unanswered. Okapi has had no independent security review.

## Step 3: Data types

"Declare" means "select this type as collected or shared". The open-web exemption is Google's rule that "you do not need to declare data collection from a webview in which users are navigating the open web". Okapi's pages render in GeckoView, which is a webview in that sense: an engine inside the app that shows the open web.

| Data type | Declare | Why | Evidence |
| --- | --- | --- | --- |
| Location: approximate, precise | No | Okapi holds the location permissions only to pass a location to a site the person allowed, while they browse it: open-web browsing. Okapi never reads, keeps or sends a location itself. | `tab/PageAsks.kt`, `ui/PageAsks.kt` |
| Personal info: name, email, user IDs, address, phone, race, political or religious beliefs, sexual orientation, other | No | No account and no forms of its own. What people type into sites is open-web browsing. Profile names stay on the device. | `profile/ProfileRepository.kt` (Room, on device) |
| Financial info | No | No purchases or payments | No billing library in `android/app/build.gradle.kts` |
| Health and fitness | No | None handled | |
| Messages: emails, SMS, other in-app messages | No | None handled | |
| Photos and videos, Audio | No | The camera and microphone reach only a site the person allowed, and a file only the site whose file field the person chose it for: open-web browsing. A photo or video the camera app takes for a file field stays in the app's cache until the next start. The QR code scanner reads camera frames in memory on the device, to find a code, and keeps none. Voice search records nothing itself: the device's own speech recognizer app listens and hands back only its text. Nothing goes to us. No media or storage permission. | `tab/UploadFiles.kt`, `ui/PageAsks.kt`, `scan/QrCamera.kt`, `ui/VoiceSearch.kt` |
| Files and docs | No | Downloads are files the person asked a site for. The engine fetches each one from that site with the Profile's cookies, and Okapi writes it to the device's Downloads folder through MediaStore, in its own process. Nothing goes to us or to a third party. | `download/SystemDownloader.kt`, `download/Refetched.kt`, `BrowserState.saveDownload` |
| Calendar, Contacts | No | No permission, none handled | `AndroidManifest.xml` |
| App activity: App interactions | No | No analytics. The engine has no telemetry set up. | [ADR 0002](../adr/0002-no-proprietary-dependencies-or-telemetry.md), `engine/Engine.kt` |
| App activity: In-app search history | See [below](#in-app-search-history) | Typed text goes to the chosen search engine for suggestions | `BrowserState.suggest` |
| App activity: Installed apps | No | The app reads no list of installed apps and sends none off the device. It asks Android only for the apps that handle one kind of request, through `<queries>`: the UnifiedPush distributors it names in Settings → Push, the app that opens a link, and the speech recognizer. | `AndroidManifest.xml` (`<queries>`, no `QUERY_ALL_PACKAGES`), `push/UnifiedPush.kt`, `handoff/AppLinks.kt`, `ui/VoiceSearch.kt` |
| App activity: Other user-generated content, Other actions | No | Bookmarks, Folders, the reading list, Site Rules and settings stay on the device. A backup file the person exports, and the encrypted sync file Okapi writes once the person turns Sync on, go only to the place the person picks, never to the developer. | `data/JrnyDatabase.kt`, `settings/Settings.kt`, `backup/`, `sync/` |
| Web browsing: Web browsing history | No | See [below](#web-browsing-history) | `library/Library.kt`, `res/xml/data_extraction_rules.xml` |
| App info and performance: Crash logs, Diagnostics, Other app performance data | No | See [below](#app-info-and-performance) | [ADR 0002](../adr/0002-no-proprietary-dependencies-or-telemetry.md) |
| Device or other IDs | No | The app reads no device ID and has no advertising ID. | Merged manifest: no `AD_ID` ([section 2](#2-check-the-final-builds-merged-manifest)) |

Sources: <https://support.google.com/googleplay/android-developer/answer/10787469> for the data types, the definition of "collect" and the open-web exemption.

### In-app search history

While someone types in the address field, `BrowserState.suggest` sends the trimmed text to the chosen engine's suggestion address, 150 ms after the last keystroke. The open-web exemption doesn't clearly cover this, because the app's own code sends the request (`HttpURLConnection` in `settings/Suggestions.kt`), not the engine, and it happens before the person searches.

It is not sent:

- when **Search suggestions** is off
- from a Private Tab (`BrowserState.suggest`, `tab.isPrivate`)
- for an address, credential-shaped text, or text with a colon before the first `/`, `?` or `#` that an `@` could still turn into credentials (`AddressInput.isSearch`)

The request carries no cookies and a generic user agent that names no device (`settings/Suggestions.kt`, `USER_AGENT`).

**D1, option A: declare it (recommended).** It matches Google's definition of "collect", which counts data sent to a third party whether or not the developer receives it. A listing that admits it can't be called misleading later.

| Question | Answer | Why |
| --- | --- | --- |
| Collected or shared? | **Collected** and **Shared** | Sent off the device to a third party, the search engine. The developer never receives it. |
| Is this data processed ephemerally? | **No** | Okapi keeps the text only in memory for one request. But the search engine's retention isn't under Okapi's control, so "ephemeral" can't be promised. |
| Is this data required or optional? | **Optional** | Every user can turn **Search suggestions** off in Settings. Private Tabs never send it. |
| Why is this data collected? | **App functionality** | Suggestions in the address field. Not analytics, advertising, personalization, fraud prevention or account management. |
| Why is this data shared? | **App functionality** | Same as above |

The listing then shows "Data shared: App activity" and "Data collected: App activity", optional, encrypted in transit, and "Data can't be deleted".

**D1, option B: claim an exemption.** Google exempts a transfer from "sharing" when a specific user action triggers it and the person expects it, and allows ephemeral processing to stay off the listing. Typing in an address field with suggestions on could be read as such an action. Weak points: suggestions are on by default, the text leaves before the person presses search, and the exemption covers sharing, not collection. Choose B only after confirming it in Play Console's help or with Google support.

Confidence for both: uncertain. Google gives no browser example.

### Web browsing history

| | |
| --- | --- |
| Answer | **Not declared** |
| Why | History, bookmarks, Tabs, downloads and site icons stay in the app's private storage, per Profile, and are left out of cloud backup and device transfer. Requests to the pages someone opens fall under the open-web exemption. That includes site icons, which come with the page, and downloads, which the person asks for. Safe Browsing: the engine downloads Google's lists of dangerous sites and checks addresses on the device; for an address that matches, it sends Google a short hash prefix, not the address. uBlock Origin decides what to block on the device, and its filter list downloads carry only the list's address ([ADR 0008](../adr/0008-ublock-origin-as-content-blocker.md)). Extension update checks send each extension's update server its id and version, not browsing data ([ADR 0009](../adr/0009-people-install-extensions.md)). Secure DNS is off by default. When the person chooses a resolver, the engine sends it the name of each site looked up, which is part of opening the page, as the network's own resolver gets it otherwise ([ADR 0011](../adr/0011-secure-dns-through-a-chosen-resolver.md)). Page translation runs on the device: the engine downloads a language's models from Mozilla only when the person asks, and the request carries the file's address, not the page ([ADR 0012](../adr/0012-translate-pages-on-the-device.md)). Push is off by default. Turned on, Okapi registers each subscribing site with the UnifiedPush distributor app the person installed and chose, an app on the device, by broadcast: a random token and the site's public key, never the site's address. The site's server sends to the distributor's server, which learns which site pushes and when; the messages are encrypted to keys that stay on the device ([ADR 0013](../adr/0013-web-notifications-and-push-without-google.md)). Extensions the person adds are their developers' own software; the add dialog shows what each says it sends. Sync is off by default. Turned on, Okapi writes an encrypted file to a folder the person picks with Android's folder picker; the app that carries the folder between their devices is one they chose, and neither the developer nor any server of Okapi's receives it ([ADR 0014](../adr/0014-sync-through-a-folder-the-person-picks.md)). "Check for new versions" is off by default. Turned on, the app asks GitHub's API for its latest release once a day, with no cookies, a user agent of only "Okapi" and no data about the person or their pages; it keeps only the version number ([ADR 0016](../adr/0016-check-for-new-versions-on-request.md)). |
| Evidence | `android:allowBackup="false"` and `res/xml/data_extraction_rules.xml` (everything excluded). `icons/SiteIcons.kt`. `engine/Engine.kt` (`ContentBlocking.SafeBrowsing`). `engine/Extensions.kt`. |
| Confidence | Verified for on-device data. Likely for icons and downloads. Uncertain for Safe Browsing (D2): Google's page doesn't say how a browser engine's own lookups count. |

### App info and performance

| | |
| --- | --- |
| Answer | **Not declared** |
| Why | Okapi has no crash-reporting SDK and no analytics, and crash reports come from people who paste a log into a GitHub issue. GeckoView sends telemetry and crash reports only when the app sets them up, and Okapi sets up neither (`engine/Engine.kt` builds `GeckoRuntimeSettings` without a crash handler or telemetry delegate). |
| Evidence | `engine/Engine.kt`. [ADR 0002](../adr/0002-no-proprietary-dependencies-or-telemetry.md). [SPEC.md](../SPEC.md), "Data protection". The dependencies in `android/app/build.gradle.kts`: AndroidX, Compose, Room, GeckoView, Guava, ZXing and kotlinx-serialization, with no crash or analytics library. |
| Confidence | Likely. |

### The engine's own traffic

The privacy policy, section "The engine's own updates", lists each host the engine contacted on a fresh start and in 10 minutes idle on an emulator, and what it is for ([#34](https://github.com/cylim/android-browser/issues/34)). None of it carries browsing data, a Profile's cookies or an identifier of the person. TODO(owner) under D2: confirm that these requests, which keep the engine's security data current, need no declaration.

## Step 4: Data usage and handling

Only **In-app search history** needs this step, and only under D1 option A. Its answers are in the [option A table](#in-app-search-history).

## Step 5: Store listing preview

Check that the preview matches the privacy policy:

- **Option A:** "Data shared: App activity". "Data collected: App activity". "Data is encrypted in transit". "Data can't be deleted". No other types.
- **Option B:** "No data shared with third parties" and "No data collected".

If the preview shows anything else, a data type was selected by mistake.

## Sources

- Data safety form, definitions and exemptions: <https://support.google.com/googleplay/android-developer/answer/10787469>
- Privacy policy requirements: <https://support.google.com/googleplay/android-developer/answer/10144311>
- Account deletion requirements: <https://support.google.com/googleplay/android-developer/answer/13327111>
- User Data policy and prominent disclosure: <https://support.google.com/googleplay/android-developer/answer/9888076>
- Foreground service declaration: <https://support.google.com/googleplay/android-developer/answer/13392821>
