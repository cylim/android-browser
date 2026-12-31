---
status: accepted
---

# uBlock Origin is the one extension Okapi installs by default

Okapi blocks ads and trackers with uBlock Origin, an extension that Okapi installs on the first start. The build downloads uBlock Origin's signed Firefox release file from its GitHub release page, checks it against a SHA-256 hash in `android/app/build.gradle.kts`, and puts the file, unchanged, into the APK's assets. On the first start, `Extensions` installs it from there as an ordinary extension, with Mozilla's signature checked, and lets it run in Private Tabs. After that it is an extension like any other ([ADR 0009](0009-people-install-extensions.md)). The person can turn it off or remove it, and a removed one isn't added again. It updates from addons.mozilla.org. The maintainer chose uBlock Origin on 2026-11-26, before the first release.

People control it with uBlock Origin's own pages, as in Firefox for Android. The page menu opens its popup for the shown Tab, which has the per-site switch, the element picker and the blocked count. Its settings page holds its settings, filter lists, own filters and trusted sites.

## Considered options

- **GeckoView's Enhanced Tracking Protection.** It knows each Profile, so a per-site exception could be per Profile. We rejected it as the content blocker because it blocks trackers only, not ads. On 2026-12-23 we turned on two of its categories, fingerprinters and cryptominers, as Firefox for Android has them on by default. The engine downloads those lists from Mozilla's servers in any case, with its Safe Browsing updates. The page menu's "Block fingerprinters" is their per-site exception.
- **Okapi's own filtering.** We rejected it. Writing and maintaining a filter engine as good as uBlock Origin's is a project of its own, and the filter lists are written for uBlock Origin's syntax.
- **uBlock Origin built in (`ensureBuiltIn`), unchanged and fixed.** We tried it first. We rejected it once people could install extensions: a built-in extension can't be removed, and it updates only with the APK.
- **uBlock Origin with a small added script** that lets Okapi set trusted sites and show the switch in Site settings. We rejected it. Every update of uBlock Origin would need the script checked again, and Mozilla's signature wouldn't cover the changed file.

## Which other extensions to install by default

We looked at the extensions people most often add for privacy and comfort. None is installed by default, because each would see every Profile's Tabs, add its own network contacts and updates, and use memory. Each also repeats something Okapi or uBlock Origin already does:

- **ClearURLs**, which strips tracking parameters from addresses. uBlock Origin's default privacy list already strips them: 223 rules in 1.77.2, among them `gclid` and `fbclid`. Its optional "AdGuard/uBO – URL Tracking Protection" list adds more.
- **Privacy Badger.** uBlock Origin's EasyPrivacy and privacy lists block the same trackers by name.
- **Cookie notice blockers**, such as Consent-O-Matic. Okapi hides the common consent tools' notices itself (see "Cookie notices, 2026-12-28"). uBlock Origin's dashboard offers four cookie notice lists, off by default, for more.
- **Dark Reader.** Okapi's "Darken pages without a dark theme" does this ([SPEC](../SPEC.md), "Dark pages").
- **Password managers**, such as Bitwarden. Android Autofill fills passwords from any password manager app.

People who want any of them can add them from addons.mozilla.org.

## Cookie notices, 2026-12-23

Brave hides cookie notices by default, and Firefox for Android does in some regions with the engine's cookie banner handling. Okapi can't turn the list on by itself:

- GeckoView 162 has no cookie banner handling. `ContentBlocking.Settings.Builder` has no `cookieBanner` call (javap), and the engine's preferences and `libxul.so` have no `cookiebanners.` preference.
- uBlock Origin reads settings from an app only through `storage.managed`. In GeckoView that comes from enterprise policies or a native manifest file, and GeckoView has neither on Android. uBlock Origin also takes no messages from other extensions.
- Changing uBlock Origin's file would break Mozilla's signature, as said above.

So the setting opens uBlock Origin's own Subscribe page, and the person turns the list on there. A second default extension, such as Consent-O-Matic, would turn notices off by default, but it clicks "Reject" on the person's behalf, adds its own updates, and sees every Profile's pages. We chose one tap in uBlock Origin over that.

## Cookie notices, 2026-12-28

The decision of 2026-12-23 left notices on for anyone who missed the one tap or answered "Keep them". That was most people. Okapi now hides them itself, and the setting is on for a new install. What else was weighed, checked again in GeckoView 162:

- **The engine's cookie banner handling.** Still absent: `ContentBlocking.Settings.Builder` has `cookieBehavior`, `cookieBehaviorPrivateMode` and `cookiePurging`, and nothing for cookie banners (javap). The engine's scripts have no cookie banner module. Firefox's handling would also reject in the person's name, which Okapi doesn't want (below).
- **uBlock Origin's cookie lists, on at the first start.** Not possible without changing its signed file. `storage.managed` reads enterprise policies, which GeckoView has no module for, or a native manifest, and the engine's `NativeManifests.sys.mjs` throws "Native manifests are not supported on android". Writing into uBlock Origin's own storage from Okapi's extension would depend on its private storage layout, which each release may change.
- **A second extension, such as Consent-O-Matic.** Rejected again: it clicks answers in the person's name, sees every Profile's pages, and adds its own updates.
- **Okapi's own rules in its built-in extension.** Chosen. `cookies.js` names each consent tool's notice by the ids and classes the tool gives it, 21 tools in all, and the background inserts them as a user style sheet into the top frame. It never clicks: the site gets no answer, so no consent. Hiding needs no list download, so Okapi contacts no new server. The rules are Okapi's own, written from each tool's markup, so no other list's license applies.

What it can't do: a notice a site wrote itself, without one of these tools, still shows unless the EasyList Cookie List's site rules, which the built-in extension carries since 28 December 2026, name it for that site, and a tool that renames its elements gets through until Okapi's rules follow. uBlock Origin's "EasyList – Cookie Notices", with thousands of site rules, stays one subscription away in its dashboard. A site that won't work without an answer gets its notice back in its Site settings. An install from before the setting is asked once and not changed.

## Consequences

- uBlock Origin can't tell which Profile a request comes from. Its trusted sites and settings apply in every Profile, and its popup and settings say so under their title.
- uBlock Origin downloads list updates from the lists' own servers, not from a server of ours, in line with [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md). The privacy policy names those servers.
- uBlock Origin is GPL-3.0. Its release file ships unchanged inside the APK as a separate program, with its own `LICENSE.txt`, and its source is its GitHub release. Okapi's own code stays MIT.
- The copy in the APK only serves the first start. A new APK with a newer copy doesn't update an installed uBlock Origin. addons.mozilla.org does. Each uBlock Origin release still needs a new version and hash in `android/app/build.gradle.kts`, so a first start gets a recent one.
- A page that opens in the first seconds after the app's first install waits until uBlock Origin runs, which takes about 3 seconds on an emulator. After 5 seconds a bar offers to load it without blocking, and only then does it load unblocked. After any later start, uBlock Origin holds requests until it is ready. If the first install fails, Okapi tries again at each start, and pages load unblocked until one succeeds.
- F-Droid builds from source. Whether it accepts a release file downloaded at build time is checked in Milestone 6.
