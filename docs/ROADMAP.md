# Roadmap

Each milestone ends with something that can be demonstrated. The scope of v1 is defined in [SPEC.md](SPEC.md).

## Milestone 0: Sign-in check (go/no-go)

A throwaway app, kept on a separate branch and never merged, that answers one question: can a WebView-based browser reliably sign in to accounts on Android 15+?

- Two Profiles, each bound to its own androidx.webkit profile.
- In each Profile, sign in to Google, Microsoft, GitHub and Apple, each with a different Account.
- Confirm that the two Profiles cannot see each other's cookies.
- Record which user agent and Client Hints changes Google needs, and how stable they look.

**Exit:** a written result appended to [ADR 0001](adr/0001-system-webview-as-engine.md). If Google sign-in is not reliable, switch the engine decision to GeckoView before Milestone 1.

## Milestone 1: Skeleton

- Gradle/Compose project with application ID `app.jrny.browser`, minSdk 35 (31 since Android 12 support, 29 since Android 10 support).
- CI builds, lints and tests every pull request that changes the app.
- One Profile and one Tab: load a page, go back and forward, reload.
- Sidebar (≥ 840dp) and Bottom Bar (< 840dp) layouts for that Tab, switching live when the window resizes. The Sidebar can collapse to a rail.

## Milestone 2: Profiles

- Create, rename, recolor and delete Profiles, with data wiped at cold start.
- Each Profile keeps its own web data, which is verified by an instrumented test.
- Active Profile switching.

## Milestone 3: Tabs and layouts

- Several Tabs per Profile, with the 5-live-Tab limit and restore after the app is killed.
- The Tab list in the Sidebar and the Tab Overview in the Bottom Bar.

## Milestone 4: Moving between Profiles and Incoming Links

- Move and Open in Profile.
- Register as a browser. Incoming Links open in the Active Profile, with the "Move to Profile…" action.

## Milestone 5: Browsing essentials

- History, bookmarks and downloads, each per Profile.
- Private Tabs.
- Search engine choice, suggestions and the Safe Browsing setting.

## Before the first release

Added to v1 after Milestone 5:

- Site Rules: send Incoming Links for matching addresses to a specific Profile.
- Pinned Tabs and folders in the Sidebar, shared with each Profile's bookmarks.
- Styling: compact rows for the Tab list, a color and color strength per Profile, and emoji for Profiles.
- Everyday browsing, in four parts:
  1. Web capabilities: file upload, camera and microphone, location, fullscreen video, HTTP sign-in, and Site settings.
  2. Links and files: links to other apps, `blob:` and `data:` downloads, the link and image menu, Share, Copy link, and Print.
  3. Page tools: Find in page, Desktop site, text size, dark pages, and pull to refresh.
  4. Tabs and data: Reopen closed Tab, Clear browsing data, and Add to Home screen.
- Backup: export Okapi's own data to a file, encrypted by default, and import it by merging or replacing.
- Bookmark files: export a Profile's bookmarks as the HTML file other browsers import, and import theirs, with a count first and Undo after.
- Extensions, moved up from after 0.2: install them from addons.mozilla.org or a file, turn them on or off, allow them in Private Tabs, open their popups and settings, and keep them updated. They work in every Profile until the person chooses some, and the UI says where each one works ([ADR 0009](adr/0009-people-install-extensions.md)).
- Content blocking, moved up from 0.2: uBlock Origin installed by default on the first start, removable like any extension. It keeps its lists up to date from the lists' own servers, not from a service of ours ([ADR 0008](adr/0008-ublock-origin-as-content-blocker.md)).

## Before the first release: GeckoView

- Pages render in GeckoView instead of Android System WebView ([ADR 0006](adr/0006-geckoview-as-engine.md)), with page dialogs, error pages and engine-built downloads.
- Sign in with two Accounts each to Google, Microsoft (personal and work), GitHub and Apple, in two Profiles ([#33](https://github.com/cylim/android-browser/issues/33)).

## Milestone 6: First public release

- Signed release APK built by GitHub Actions and published on GitHub Releases, for `arm64-v8a` (`-PgeckoAbi=arm64-v8a`), as `okapi-arm64-v8a.apk`. The website's download buttons open the latest release, and its install steps name that file ([#31](https://github.com/cylim/android-browser/issues/31)).
- Check that the build meets F-Droid's requirements. F-Droid usually builds GeckoView from source, and the build downloads uBlock Origin's release file.
- A routine for taking each GeckoView security release, about every 4 weeks, and each uBlock Origin release ([#32](https://github.com/cylim/android-browser/issues/32)).

## After the first release

Each item closes a gap between Okapi and Chrome or Firefox for Android. Items that add a network service need an ADR first ([ADR 0002](adr/0002-no-proprietary-dependencies-or-telemetry.md)).

- Push for web notifications works through UnifiedPush, without a Google push service ([#35](https://github.com/cylim/android-browser/issues/35), [ADR 0013](adr/0013-web-notifications-and-push-without-google.md), proposed). Checked on the tablet emulator on 2026-12-25 with the F-Droid ntfy 1.26.0 app and a local ntfy 2.39.0 server: a page's push, encrypted and signed by a local script, showed its notification while Okapi was closed, and the tap opened the site's Tab in its Profile. Left: a check against a public site's push server, and the private key in Android's keystore.
- Passkeys, once GeckoView reaches Android's Credential Manager without Google's FIDO library ([ADR 0017](adr/0017-passkeys-wait-for-geckoview.md), [#36](https://github.com/cylim/android-browser/issues/36)).
- Memory use and download size measured on real phones, to check the live-Tab limit that the device's memory sets ([#45](https://github.com/cylim/android-browser/issues/45), [emulator measurements with 2 to 4 GB](research/live-tab-memory.md)).
- Android 8 and 9, which GeckoView supports. Okapi runs on Android 10 and later, as Chrome does. Going lower needs the same audit as Android 10 had: lint's NewApi check, a path for each newer call, and the device tests on that version ([#44](https://github.com/cylim/android-browser/issues/44)).
- A separate set of extensions per Profile, with each Profile's own settings for an extension such as uBlock Origin, if GeckoView adds a switch per session context. Today an extension can be kept to chosen Profiles by turning it off and on as the Profile shown changes ([#43](https://github.com/cylim/android-browser/issues/43)).
- Sync between devices through a folder the person picks, which an app they already use carries ([#38](https://github.com/cylim/android-browser/issues/38), [ADR 0014](adr/0014-sync-through-a-folder-the-person-picks.md), proposed). Built: bookmarks, Folders, reading list, history when chosen, Profiles and the other devices' open Tabs. Checked on 2026-12-25 between the phone and tablet emulators, with adb copying the folder: two Profiles, bookmarks, a delete, an edit on each side, a wrong passphrase refused, and a Tab sent to the phone that opened there once. Checked on 2026-12-26 with Syncthing-Fork 2.2.0.2 on both emulators and Syncthing 2.2.0 between them, every outside connection off ([security-observations.md](security-observations.md)). That run found conflict copies read as devices and a cleared phone's old file offered for good, both fixed since: copies are merged as their device, a phone knows its own old file by a hashed mark, and the dialog lists the devices with a Remove button. Left: a check with a cloud drive's app, which may deliver late or one device's file without the other's, and sync of the Profiles each extension works in and of Site settings, which stay on each device for now.
- A native speaker checks each of the 17 translations, starting with the words in [docs/translations.md](translations.md).
- Folders within Folders. A bookmark file from another browser comes in with each inner Folder as one Folder named by its path ("Bookmark files" in SPEC). Nesting needs a parent in the database, in sync's and backups' formats, and in the Sidebar, the Bookmarks panel, the Tab Overview, drag and its TalkBack actions, and Undo.
- Google Play release.

Decided against: a news or content feed on the Start Page, including feeds the person adds ([#46](https://github.com/cylim/android-browser/issues/46)). SPEC, "Out of scope for v1", gives the reasons.
