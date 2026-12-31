# Play Console App content declarations

This page lists the answers Okapi, a browser by JRNY, gives on the **Policy and programs** > **App content** page in Play Console, and why each answer is true. It covers every declaration except the privacy policy and the Data safety form, which have their own documents.

Terms such as Profile, Tab and Private Tab mean what [GLOSSARY.md](../../GLOSSARY.md) says. The Play release is listed under "After v1" in [ROADMAP.md](../ROADMAP.md), so nothing here has been submitted yet.

Each answer carries one of two labels:

- **Verified**: Google's help page states the rule, and the repo shows the fact Okapi's answer rests on.
- **Confirm in Play Console**: Google's pages don't settle the wording or the outcome. Read the form before you answer.

## Facts these answers depend on

1. **The engine.** Pages render in GeckoView, Mozilla's engine, which ships inside the app ([ADR 0006](../adr/0006-geckoview-as-engine.md)). Okapi sets up neither telemetry nor crash reporting in it (`engine/Engine.kt`).
2. **Search suggestions and credentials.** `AddressInput.isSearch` keeps text with a colon before its first `/`, `?` or `#` on the device while it is typed, so `admin:hunter2` isn't sent before the `@` arrives. `AddressInputTest` and `BrowserStateTest.whatIsTypedGoesToTheSearchEngineOnlyWhenItMay` test it. A search with an early colon, such as `python: list comprehension`, gets no search engine suggestions as a result.

## Answers at a glance

| Declaration | Answer | Label |
| --- | --- | --- |
| Ads | No | Confirm in Play Console |
| App access | All functionality is available without special access | Confirm in Play Console |
| Content rating | Category "Utility, Productivity, Communication, or Other". No to every content question. Yes to unrestricted internet access | Confirm in Play Console |
| Target audience and content | 18 and over only. The listing doesn't appeal to children | Verified |
| News apps | Not a news app | Confirm in Play Console |
| Health apps | "My app doesn't provide any health features" | Verified |
| Financial features | "My app doesn't provide any financial features" | Verified |
| Government apps | Not a government app | Confirm in Play Console |
| COVID-19 contact tracing and status apps | Not a COVID-19 contact tracing or status app | Confirm in Play Console |
| Data deletion and accounts | No account creation. No deletion URL | Verified |
| Advertising ID | Doesn't use the advertising ID | Verified |
| Sensitive permissions | No declaration today. Okapi requests `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION` for sites the person allows. `ACCESS_FINE_LOCATION` needs a declaration for API 37 apps from 27 January 2027 | Check before release |
| Foreground services | Declare `FOREGROUND_SERVICE_DATA_SYNC`: downloads that go on after the person leaves the app | Confirm in Play Console |
| Default browser role | No declaration exists for it | Verified |

## Ads

**Answer:** No, the app doesn't contain ads.

**Why:** Okapi has no ad SDK, no house ads and no sponsored content. Its own screens are its UI and the Start Page, which shows the Profile's Pinned Tabs and recent pages and makes no network requests. The dependencies in `android/app/build.gradle.kts` are AndroidX, Compose, Room, GeckoView, Guava and kotlinx.serialization, and the APK carries uBlock Origin. None of them serves ads.

Ads on websites the person opens belong to those sites. Google's ads help page doesn't discuss browsers, so this answer rests on the plain meaning of "your app contains ads". If a later version adds anything Okapi itself promotes, such as sponsored tiles on the Start Page, the answer becomes Yes.

**Label:** Confirm in Play Console.

## App access

**Answer:** All functionality is available without special access.

**Why:** Okapi has no sign-in, accounts, server, paywall or region lock of its own. A reviewer installs it and can open pages, create Profiles, open Private Tabs and add Site Rules at once. Sites the person signs in to are outside the app, and a reviewer doesn't need credentials for them. Leave the instructions empty.

**Label:** Confirm in Play Console. Google's page describes when instructions are needed, not how an app with no restrictions answers.

## Content rating

Every app needs an IARC rating, and Google removes apps without one. IARC assigns the rating at once when you submit the questionnaire.

### Fill in the questionnaire

1. Enter the contact email for IARC correspondence. TODO(owner): IARC contact email. Don't commit it to the repo.
2. Choose the category **Utility, Productivity, Communication, or Other**. Google's description of this category lists "Search apps, browsers" under Other.
3. Answer each question about Okapi's own content and features, using the table below.
4. Submit, then apply the rating.

Google's help page doesn't print the questions, and IARC can reword them. The table names each question by topic. Match the topic to the question on screen. For any question the table doesn't cover, the rule is the same: Okapi ships no content of its own besides its UI and the Start Page, so the answer is No unless the question is about access to the web.

| Question topic | Answer | Why |
| --- | --- | --- |
| Violence, blood, fear or horror | No | Okapi ships no media or stories. |
| Sexuality or nudity | No | Same. |
| Profanity or crude humor | No | Okapi's strings are UI labels. |
| Drugs, alcohol or tobacco | No | Same. |
| Gambling, simulated or real | No | Okapi has no games and no betting. |
| Hate speech or discriminatory content | No | Same. |
| Users interact or exchange content with each other in the app | No | Okapi has no chat, comments, accounts or server. Nothing one person does in Okapi reaches another Okapi user. |
| The app shares the user's location with other users | No | Okapi passes a location only to a site the person allowed. No other Okapi user ever gets it. |
| Digital purchases | No | Okapi sells nothing. Purchases on websites happen on the open web. |
| Unrestricted internet access, for example a web browser | **Yes** | Okapi is a general-purpose browser. It opens any `http` or `https` address and has no content filter. |

### What to expect

IARC returns a rating for each region. The likely result is the following:

- The **Unrestricted Internet** interactive element. IARC lists it next to the age rating. ESRB defines it as "Provides unrestricted access to the internet (e.g., browser, search engine)" and says interactive elements "do not influence the rating assignment of a product".
- Possibly PEGI's **Parental Guidance** icon, which Google describes for "portal" apps that offer a broad, variable range of content.
- An age rating based on Okapi's own content. With No to every content question, that is often the lowest tier in each region.

No official source states a typical rating for a browser, and some third-party posts report Teen or 12+ for browsers. Treat whatever IARC returns as the answer. Don't edit questionnaire answers to push the rating down.

### When to submit it again

Submit the questionnaire again when a change affects the answers. Examples: a feature where Okapi users see each other's content, sync through a server, purchases, or content Okapi itself supplies, such as a feed on the Start Page.

**Label:** Confirm in Play Console. The category is verified. The outcome is not.

## Target audience and content

Play asks for the ads answer, the app access answer and the privacy policy before this section. Review of this section can take up to 7 days.

**Answer:** Select **18 and over** only. Leave every younger age group unselected.

**Why:**

- Play says to select age groups that include children only if the app is truly designed for all ages. Okapi gives unfiltered access to the whole web. It has no content filter and no parental controls, and `docs/SPEC.md` plans neither for v1.
- Selecting any group under 13 brings in the Families policy. Content that children can reach must suit them, and one listed violation is links to sites with policy-violating content. An unfiltered browser can't meet that.
- Okapi is built for people who keep separate Accounts on the same site, such as work and personal Google Accounts. That is an adult use.

13 and over is also a valid answer under Play's rules, because the Families policy starts below 13. This page recommends 18 and over because nothing in Okapi is designed for teenagers. TODO(owner): confirm the age groups.

**Store listing appeal:** If Play Console asks whether the listing could unintentionally appeal to children, answer No. Keep it true. Profiles can have an emoji avatar, so screenshots with emoji Profiles are fine, but don't use cartoon art, child characters or child-oriented wording in the icon, feature graphic or description. Play may reject an app whose listing appeals to children when the app isn't designed for them.

**Restrict Minor Access:** Play offers this setting for apps for adults only. Okapi has no adult content of its own, and the 18 and over choice is about staying out of the Families policy, so this page doesn't recommend turning it on. TODO(owner): decide.

**Label:** Verified.

## News apps

**Answer:** No, Okapi isn't a news app.

**Why:** The declaration covers apps in the News and Magazines category, apps that describe themselves as news, and apps with news-category attributes, including aggregators. Okapi's category is Communications, which Google's category list describes as including browsers. Okapi publishes no articles, and the Start Page shows the Profile's own Pinned Tabs and recent pages, not a feed. Play Console prompts only in-scope apps, so this question may not appear at all.

**Label:** Confirm in Play Console.

## Health apps

**Answer:** "My app doesn't provide any health features".

**Why:** Every app on a closed testing, open testing or production track must complete this declaration, including apps with no health features. Okapi has none. Health sites the person opens are open-web browsing.

**Label:** Verified.

## Financial features

**Answer:** "My app doesn't provide any financial features".

**Why:** Every app on a closed testing, open testing or production track must complete this declaration. Okapi has no payments, wallet, loans, trading or crypto features. It stores no passwords. Password managers work through Android Autofill. Banking sites the person opens are open-web browsing.

**Label:** Verified.

## Government apps

**Answer:** No, the app isn't developed by or on behalf of a government.

**Why:** Developers have had to complete this declaration since January 31, 2023. Okapi is an open-source project with no government affiliation, and it shows no government information of its own. The help page doesn't spell out how a non-government app answers, so read the options on screen.

**Label:** Confirm in Play Console.

## COVID-19 contact tracing and status apps

**Answer:** Okapi isn't a publicly available COVID-19 contact tracing or status app.

**Why:** Okapi has no health features and no contact tracing.

**Label:** Confirm in Play Console. The research for this page found no current Google page for this declaration. If Play Console no longer shows it, skip it.

## Data deletion and accounts

This question sits inside the Data safety form, which has its own document. The parts that don't depend on the Data safety answers are below.

**Answer:**

- **Account creation:** Okapi doesn't let users create an account, inside or outside the app.
- **Account deletion URL:** None. It's required only for apps with account creation.

**Why:** Okapi has no accounts of its own and no server. A Profile is a local browsing identity on the device, not an app account. Deleting a Profile wipes its on-device data. Its history, bookmarks, Folders and list of downloads go at once, and its web data goes at the next cold start. Downloaded files stay on the device.

Every developer must still answer the data deletion questions. If the Data safety form declares no collected data, the follow-up questions don't appear. If the owner declares search suggestions as collected, answer No to the question about whether users can request deletion. Okapi never receives the typed text, the chosen search engine does, so Okapi has nothing to delete. Don't claim the deletion badge on the strength of Profile deletion, because that doesn't touch what the search engine received.

**Label:** Verified for account creation. The follow-up depends on the Data safety decision (D1 in [data-safety.md](data-safety.md)).

## Advertising ID

**Answer:** No, the app doesn't use the advertising ID.

**Why:** Apps that target Android 13 or higher and use the advertising ID must declare `com.google.android.gms.permission.AD_ID`, and SDKs can merge it in without the developer noticing. The answer must match the merged manifest.

On 2026-12-29 the merged debug manifest had no `AD_ID` and no other ads permission. Its `uses-permission` entries are `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `FOREGROUND_SERVICE_DATA_SYNC`, `RUN_USER_INITIATED_JOBS`, `POST_NOTIFICATIONS`, `USE_BIOMETRIC`, `ACCESS_LOCAL_NETWORK`, `CAMERA`, `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, and `app.jrny.browser.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, and the GitHub build adds `REQUEST_INSTALL_PACKAGES`. AndroidX Core adds the last one, and Okapi defines it itself with `protectionLevel="signature"`, so it covers only Okapi's own broadcast receivers.

Okapi also has no Google Play Services ([ADR 0002](../adr/0002-no-proprietary-dependencies-or-telemetry.md)), so nothing in it can read the advertising ID.

To check again, for example after a Dependabot update:

```sh
cd android
./gradlew :app:processReleaseMainManifest -PplayStore -q
grep 'uses-permission' app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml
```

If the output names `AD_ID`, find the dependency that adds it before you answer. Check the final `.aab` too, for example with bundletool's `dump manifest` command, because the bundle is what Play reads.

**Label:** Verified.

## Sensitive permissions

**Answer:** No permission declaration applies today. Play Console shows these forms only for restricted permissions, and Okapi requests none. From 27 January 2027, `ACCESS_FINE_LOCATION` needs one, and from 25 August 2027 the Local Network permission does (see below).

**Why:** Play's declaration forms cover SMS and Call Log, `QUERY_ALL_PACKAGES`, background location, `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO`, `MANAGE_EXTERNAL_STORAGE`, Accessibility services, `REQUEST_INSTALL_PACKAGES`, `USE_EXACT_ALARM`, `USE_FULL_SCREEN_INTENT` and Health Connect. Okapi requests the permissions listed under "Advertising ID". None of them is on the list: the location permissions are foreground only, with no `ACCESS_BACKGROUND_LOCATION`. The AndroidX permission above is Okapi's own signature permission and isn't on it either.

Okapi holds the camera, microphone and location permissions only for sites. A site gets them only after the person allows that site in that Profile, and Android asks for its own permission the first time a site needs it, never before (SPEC, "Site permissions and Site settings"). Okapi doesn't request a storage permission: it writes downloads to the Downloads folder through MediaStore, which needs none for an app's own files. It asks for `POST_NOTIFICATIONS` at the first download, for the download's progress and end, and the download runs either way. `USE_BIOMETRIC` lets "Lock this Profile" and "Lock Private Tabs when you leave" show Android's own prompt; Okapi never sees a fingerprint or face.

**Coming for apps that target API 37:** Okapi targets API 37, and Play's permissions policy announces two declarations for such apps:

- `ACCESS_FINE_LOCATION` needs a declaration from 27 January 2027.
- The Local Network permission needs a declaration from 25 August 2027, and only for core functionality where device pickers aren't enough.

Okapi requests `ACCESS_FINE_LOCATION`, so its declaration applies: sites such as maps ask for a precise location, and the person can choose approximate in Android's dialog. Okapi requests the Local Network permission, `ACCESS_LOCAL_NETWORK`, so that declaration applies too. Android 17 lets an app reach a device on the person's network only with it, and Okapi asks for it the first time the person opens a router, a printer or a NAS by its address (`tab/LocalNetwork.kt`, SPEC, "Data protection"). A device picker isn't enough: the person types the address, and no picker lists a router's admin page. Pages still can't reach these devices with it. The policy page doesn't say whether browsers get an exception. Check again before release.

**Label:** Verified for today's manifest. The API 37 items are announcements.

## Foreground services

**Answer:** Declare `FOREGROUND_SERVICE_DATA_SYNC` for `DownloadService`.

**Why:** Okapi writes a download in its own process, from the response the engine fetched with the Profile's cookies. `download/DownloadService.kt` is a foreground service of type `dataSync` that keeps the process alive while files are written, with one progress notification, and stops when the last file ends. The person started each download and agreed to it. From Android 14 downloads run in a user-initiated data transfer job (`DownloadJob` in `download/DownloadGuard.kt`), and the service runs them only on Android 10 to 13 or when Android refuses the job. Android limits `dataSync` to six hours a day from Android 15, and the job has no such limit; a download Android ends stays failed with "Retry" (SPEC, "Browsing features"). Play asks for a description of the task and a short video of it: start a large download, leave the app, and show the notification.

**Label:** Confirm in Play Console. Check that Play's page still accepts `dataSync` for user-started downloads, or whether it asks for a user-initiated data transfer job instead.

## Default browser role

**Answer:** Nothing to declare. Play Console has no form for the browser role.

**Why:**

- The manifest's `VIEW` filter for `http` and `https`, with the `DEFAULT` and `BROWSABLE` categories, is what makes Android list Okapi as a browser.
- The menu offers "Set as default browser" while Okapi doesn't hold the role. `MainActivity.askToBeDefaultBrowser()` calls `RoleManager.createRequestRoleIntent(RoleManager.ROLE_BROWSER)`, and Android shows its own dialog. The person must agree. Okapi can't take the role silently.
- Play's default-handler rules cover only the SMS and Call Log permission groups, which require the app to be the default SMS, Phone or Assistant handler. Okapi requests neither group.
- The Deceptive Behavior policy's only browser rule is not to change a person's browser settings or bookmarks without consent. Okapi changes no other browser's settings, and Android's dialog is the consent for the role.

**Passkeys are separate.** Passkeys need approval as a privileged browser from Google Password Manager and from each other credential provider ([ADR 0006](../adr/0006-geckoview-as-engine.md)). That approval isn't a Play Console declaration, and Okapi doesn't claim passkey support until it has it.

**Label:** Verified.

## Policy points for a browser

These aren't App content forms, but a reviewer checks them, and a browser touches each one.

### Webviews and affiliate spam

Play doesn't allow apps that wrap one website in a webview without the site owner's permission, or that exist to drive affiliate traffic. Okapi opens any site the person chooses, wraps no single site and earns no referral credit. Describe it in the listing as a web browser, not as a front end for any one site.

### JavaScript bridges, extensions and executable code

Apps may not download executable code from outside Google Play. JavaScript run by a browser is exempt. A listed violation is a webview with a JavaScript interface that loads untrusted content. Okapi talks to pages only through its own built-in extension (`engine/PageBridge.kt`), whose messages reach the app through GeckoView's `setMessageDelegate`. The app answers only that extension, and only the messages it knows. Extensions people add from addons.mozilla.org are JavaScript run by the engine, signed by Mozilla, as Firefox for Android installs them ([ADR 0009](../adr/0009-people-install-extensions.md)). No dex, JAR or native code is downloaded.

### Accurate claims

The Deceptive Behavior policy requires the title, description, icon and screenshots to match what the app does. Claim only what `docs/SPEC.md` and `CHANGELOG.md` support:

- "No telemetry" is accurate: Okapi sets up neither telemetry nor crash reports in GeckoView. The engine still keeps its security data current and checks Safe Browsing while it is on; the privacy policy names each host.
- Ad blocking is accurate: uBlock Origin is installed and on by default ([ADR 0008](../adr/0008-ublock-origin-as-content-blocker.md)).
- Typed credentials are never sent for suggestions, including before the `@` is typed.
- Don't claim the known limits away. Okapi has no passkeys and no built-in password manager.

### Impersonation

Okapi renders pages with GeckoView, Mozilla's engine. Saying so is a fact and is fine. The developer name, title, icon and screenshots must not suggest a link with Mozilla, Firefox, Google or Chromium. Show Okapi's own UI and the Start Page in screenshots rather than third-party sites and logos. The screenshot advice is an inference from the policy, not policy text.

### Repetitive content

The Spam policy disallows apps that repeat an experience already on Play. Lead the description with what only Okapi does: Profiles with separate web data, Move and Open in Profile, Site Rules for Incoming Links, Pinned Tabs and Folders, and Private Tabs.

### Working functionality

Play rejects apps that crash, freeze or fail to load. Reviewers must be able to open pages. Before each submission, smoke-test the release build on a clean device. Private Tabs set `FLAG_SECURE`, so a reviewer's screenshots of a Private Tab come out blank. That is intended, not a fault.

### User-generated content

The UGC policy covers content that users contribute and other users of the app can see, and it names "specialized browsers or clients to direct users to a UGC platform". Okapi hosts no content and has no accounts or server, and nothing one person does in Okapi reaches another Okapi user. It isn't a client for one platform. The policy has no carve-out for general-purpose browsers, so this conclusion rests on the definition.

### Prominent disclosure for search suggestions

Search suggestions are on by default. While the person types, Okapi sends the text to the chosen search engine: Google by default, or Bing, DuckDuckGo, Brave Search, Startpage, Ecosia or Qwant. A search engine the person gives by its address is never asked for suggestions. Play requires an in-app disclosure during normal use, before collection, when data handling may be outside what a person expects.

Today the disclosure is in Settings only. With Google chosen, the text under the **Search suggestions** switch reads: "What you type in the address field is sent to Google to suggest searches. Addresses are not sent, and nothing is sent from a Private Tab." One can argue that people expect a browser's address field to suggest searches. A one-time notice on first use would remove the doubt. TODO(owner): decide, and keep the decision consistent with the Data safety answer for "In-app search history".

## Owner to-do list

- [x] Fix the bug that sends credential-shaped text before the `@` is typed.
- [x] Link the privacy policy from inside the app: Settings → About.
- [ ] Record the video for the `dataSync` foreground service declaration.
- [ ] TODO(owner): add the developer name, exactly as Google Play shows it, to both copies of the privacy policy ([privacy-policy.md](privacy-policy.md) and `website/public/privacy.html`).
- [ ] TODO(owner): IARC contact email, entered in Play Console only.
- [ ] Confirm the target age groups: 18 and over, or 13 and over.
- [ ] Decide on Restrict Minor Access.
- [ ] Decide whether search suggestions need a first-use notice.
- [ ] Re-run the merged-manifest check on the release `.aab` before the first upload.
- [ ] Check whether Play Console still shows the COVID-19 declaration.
- [ ] Before release, check the Local Network and `ACCESS_FINE_LOCATION` declarations for API 37 apps.

## Sources

Google pages, as gathered for this document. Re-read them before you submit, because Play's forms change.

- [Prepare your app for review: ads, app access and other declarations](https://support.google.com/googleplay/android-developer/answer/9859455)
- [Content ratings](https://support.google.com/googleplay/android-developer/answer/6159978) and [content rating policy](https://support.google.com/googleplay/android-developer/answer/9898843)
- [IARC](https://globalratings.com/about/) and the [ESRB ratings guide](https://www.esrb.org/ratings-guide/)
- [Target audience and content](https://support.google.com/googleplay/android-developer/answer/9867159) and the [Families policy](https://support.google.com/googleplay/android-developer/answer/9893335)
- [News apps declaration](https://support.google.com/googleplay/android-developer/answer/16189314)
- [Health apps declaration](https://support.google.com/googleplay/android-developer/answer/14738291)
- [Financial features declaration](https://support.google.com/googleplay/android-developer/answer/13849271)
- [Government apps declaration](https://support.google.com/googleplay/android-developer/answer/9514050)
- [Account and data deletion](https://support.google.com/googleplay/android-developer/answer/13327111)
- [Advertising ID](https://support.google.com/googleplay/android-developer/answer/6048248)
- [Permissions policy](https://support.google.com/googleplay/android-developer/answer/9888170)
- [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager)
- [Spam and minimum functionality](https://support.google.com/googleplay/android-developer/answer/9899034) and [limited functionality](https://support.google.com/googleplay/android-developer/answer/9898783)
- [Device and network abuse](https://support.google.com/googleplay/android-developer/answer/9888379)
- [Deceptive behavior](https://support.google.com/googleplay/android-developer/answer/9888077), [impersonation](https://support.google.com/googleplay/android-developer/answer/9888374) and [misrepresentation](https://support.google.com/googleplay/android-developer/answer/9888689)
- [User generated content](https://support.google.com/googleplay/android-developer/answer/9876937)
- [User data and prominent disclosure](https://support.google.com/googleplay/android-developer/answer/9888076)
- [Foreground service declaration](https://support.google.com/googleplay/android-developer/answer/13392821)
