---
status: accepted
---

# Site isolation for every site, in isolated page processes

Okapi's promise is that Profiles stay apart. The engine's session contexts keep cookies, storage and connections apart ([ADR 0004](0004-profile-web-data-is-named-by-profile-id.md)). This ADR is about the layer below: what a page can reach once it breaks its renderer through a bug in the engine. Okapi keeps each site of each Profile in page processes of its own, and now runs each page process as an isolated Android process.

## What GeckoView 162 does by default

Observed on 2026-12-27 with GeckoView 162 on the emulator (`JRNY_Pixel_7_API_37`, Android 17), with the engine's own settings, before this change:

- `fission.autostart` is `true` and `fission.webContentIsolationStrategy` is `1`, which isolates every site. Both are the engine's defaults, read with `GeckoPreferenceController`. Mozilla's `StaticPrefList.yaml` for 162 has the same values, and notes that Firefox for Android overrides the strategy through Nimbus.
- So each site of each Profile already had a process of its own. The engine names each process by its site and its store, for example `webIsolated=http://10.0.2.15^geckoViewUserContextId=gvctx…`. A Private Tab store adds `privateBrowsingId=1` and a context of its own.
- With the strategy at `0`, which isolates nothing, Profiles still never share a process: the engine keys the shared `web` process by the session context too (`web=^geckoViewUserContextId=…`). The sites of one Profile then share that Profile's 2 processes.
- Every page process ran as the app's own Android user (`u0_a…`). A renderer that an attacker controls can then open every file the app can, and the engine keeps every Profile's cookies in one `cookies.sqlite`, keyed by context. The renderer also holds the app's Android permissions: camera, microphone and location, once the person grants them to Okapi.

So the scorers' premise, that Profiles share page processes, was wrong for GeckoView 162. The gap was the last point: a broken renderer runs as the app.

## What each setting protects

- `fissionEnabled` with `STRATEGY_ISOLATE_EVERYTHING` keeps each site of each store in its own processes. A renderer bug in one site's page then reaches only what the engine gave that process: that site's pages in that store.
- `STRATEGY_ISOLATE_HIGH_VALUE`, the strategy `2`, isolates only the sites with a saved password, a sign-in the engine detected or a `Cross-Origin-Opener-Policy` header. The other sites of a Profile share its processes.
- `isolatedProcessEnabled` runs each page process as an Android isolated process: a user id of its own, with no permissions and no access to the app's files.
- `appZygoteProcessEnabled` gives the same protection, and starts each page process from a zygote of the app's own that has the engine loaded already. Its Javadoc says that it takes precedence over `isolatedProcessEnabled`. It needs Android 10, Okapi's lowest version.

## What Firefox, Chrome and Brave ship

- Firefox for Android turned site isolation on by default in 147 ([bug 2003658](https://bugzilla.mozilla.org/show_bug.cgi?id=2003658)). Pages then sometimes went back to the previous page after a new one loaded ([bug 2011319](https://bugzilla.mozilla.org/show_bug.cgi?id=2011319)). Mozilla traced that to a page process crash while a site is isolated ([bug 2012435](https://bugzilla.mozilla.org/show_bug.cgi?id=2012435)). People saw it on Samsung phones, on sites they were signed in to, such as Google search. The bug was still open on 2026-05-31. Firefox 147.0.2 set the strategy to `0` in every build except Nightly ([bug 2011886](https://bugzilla.mozilla.org/show_bug.cgi?id=2011886)).
- Firefox 162's `nimbus.fml.yaml` still sets `isolationStrategy: 0` by default, and `2` on Nightly. Its `isolated-content-processes` feature, which turns on `isolatedProcessEnabled` and `appZygoteProcessEnabled`, is off by default.
- Chrome for Android isolates only the sites people sign in to and the sites that send `Cross-Origin-Opener-Policy`, on phones with at least 2 GB of memory ([Chromium's Site Isolation page](https://www.chromium.org/Home/chromium-security/site-isolation/)). Its renderers run as isolated processes. Brave for Android is built on Chromium.

## Decision

- Okapi sets `fissionEnabled(true)` and `STRATEGY_ISOLATE_EVERYTHING`. They are the engine's defaults, and naming them keeps them if an engine update changes a default.
- Okapi sets `appZygoteProcessEnabled(true)`, so every page process is an isolated process.
- `ProcessIsolationTest` pins the three settings. On the device it shows that no two Profiles, no Private Tab store and its Profile, and no two sites share a page process, and that each page process runs as an isolated user id. Without the zygote setting, the test fails on the user id. With the strategy at `0`, it fails on a Profile's third site.

## What a broken renderer can still reach

- The pages, cookies and storage of the one site and store that its process shows, while the process shows them.
- The messages it may send to the engine's main process and to its GPU process, which run as the app. A second bug in one of them escapes the isolated process. Chrome's renderers have the same limit.
- Not the app's files, another Profile, another site of its own Profile, or the app's Android permissions.

## Considered options

- **Leave the engine's defaults.** Site isolation stays on until an engine update changes it, and every page process keeps the app's files. Rejected, because the gap stays.
- **`STRATEGY_ISOLATE_HIGH_VALUE`, as Firefox 147 shipped.** It saves processes, but every other site of a Profile shares processes, and Mozilla saw its crash with this strategy. Rejected.
- **`STRATEGY_ISOLATE_NOTHING`, as Firefox ships now.** It avoids Mozilla's open crash, and Profiles still keep their own processes. A renderer bug then reaches every site of its Profile. Rejected while Okapi's suite passes with every site isolated.
- **`isolatedProcessEnabled` without the zygote.** It gives the same protection, and each page process took about 15 MB more than one from the zygote. Rejected.

## Cost

`LowMemoryTest` measured each choice on emulators with 2, 3 and 4 GB of memory and the live-Tab limit reached ([live-tab-memory.md](../research/live-tab-memory.md)):

- A page process from the app's zygote took about 15 MB less than a plain one, and the zygote itself took 5 to 18 MB.
- With the strategy at `0`, two sites of a Profile shared one process, so the same Tabs needed fewer processes.
- Pages loaded in about the same time with every choice. The exception: the first page after a cold start on Android 10 took 4.1 seconds from the zygote, against 1.3 seconds without it.
- In every run, Android's memory killer ended the page that grew without end, and the app's main process lived on.

## Consequences

- The whole device suite passed with these settings on the phone (Android 17), and 425 tests that load pages, download, play media, push, use extensions, Custom Tabs and two windows ran on Android 10. All passed except `DownloadNotificationActionsTest#pauseAndThenResumeOnTheNotificationFinishTheFile`, which fails on Android 10 with and without this change.
- Mozilla's open crash may reach Okapi on real phones, which the emulators don't show. When a page process ends, its Tab loads the page again by itself. A page whose process ends again within 30 seconds says "This page stopped working." (SPEC, "Tabs"). If people report Tabs that go back by themselves, set the strategy to `0` and keep the isolated processes, which Mozilla doesn't blame.
- `ProcessIsolationTest` must pass for each engine update ([engine-releases.md](../engine-releases.md)).
