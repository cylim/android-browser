---
status: accepted
---

# People install extensions from addons.mozilla.org, for every Profile or for the Profiles they choose

People can add any extension that Mozilla has signed and that works in Firefox for Android: from addons.mozilla.org in a Tab, or from a `.xpi` file. They can turn each one off, let it run in Private Tabs or not, choose the Profiles it works in, open its settings and remove it, in Settings → Extensions. The page menu opens each extension's popup. GeckoView runs them: one set of extensions per engine, so an extension works in every Profile until the person chooses some. The maintainer decided this on 2026-11-26, before the first release. Choosing Profiles was added on 2026-12-24 ([#43](https://github.com/cylim/android-browser/issues/43)).

## How it works

- addons.mozilla.org's "Add to Firefox" button links to the extension's file. A Tab that gets a response of type `application/x-xpinstall`, from a load the person started with a tap, hands its address to the engine's installer instead of offering a download. One a page starts by itself is dropped, so a page can't open the question again and again. The engine downloads the file again and checks Mozilla's signature. Pages get no install API: `extensionsWebAPIEnabled` stays off.
- Before anything is installed, Okapi asks. Its dialog lists what the extension can do, in the person's words, says that it works in every Profile and can see the pages open in all of them until the person chooses its Profiles, and offers Run in Private Tabs, off by default. An update that asks for more permissions, and an extension that asks for an optional one, also ask first.
- An extension's own pages, its popup and its settings, open in Okapi's sheet and panel, with Okapi's page dialogs and Android's file picker. A web page an extension opens goes to a new Tab of the Active Profile.
- Okapi checks for updates once a day, at start, and when the person taps "Check for updates". GeckoView asks each extension's update server: addons.mozilla.org for an extension from there, or the server a file-installed extension names in its manifest (`update_url`). It sends the extension's id and version and details of the engine and device, not browsing data.

## Extensions limited to some Profiles

GeckoView has no switch that keeps an extension out of one Profile. Okapi puts each Profile in its own session context (`contextId`, [ADR 0004](0004-profile-web-data-is-named-by-profile-id.md)). The engine's own per-container checks for extensions read `userContextId`, which GeckoView leaves at 0 for every session context: `canAccessContainer` in `Extension.sys.mjs`, checked from `WebRequest.sys.mjs`, `ProxyChannelFilter.sys.mjs` and `ext-tabs-base.js`. Content scripts never check it. A second `GeckoRuntime` per Profile is refused: GeckoView allows one per process, and its content processes are fixed services in the AAR's manifest.

So Okapi turns an extension on and off as the shown Profile changes, with the engine's own embedder switch (`WebExtensionController.enable` and `disable` with `EnableSource.APP`). That switch is apart from the person's own on and off switch, which uses `EnableSource.USER`. `ExtensionGate` keeps one rule: an extension that Okapi lets run never runs beside a page or a file of a Profile it doesn't work in.

- Before the first load of any page of a Profile, every extension that doesn't work there is turned off, and the load waits for the engine to confirm. With nothing limited, nothing waits and the engine isn't asked.
- When a Profile is shown, the live Tabs of every Profile that an extension working there doesn't work in are unloaded. After 300 ms, the extensions that work there are turned on, and only when no page of those Profiles is still live and no file of theirs, such as a download, is still coming from the engine.
- A download that is fetched again for a retry waits until its Profile is shown with its extensions on.
- The engine keeps the embedder switch across restarts. Whatever state the app stopped in, the first load of a page turns off what doesn't work in its Profile, and the next Profile shown turns on what does.

An extension with the `cookies` permission can't be limited. `cookies.getAll({})` builds its query in `ext-cookies.js` (`oaFromDetails`) without `geckoViewSessionContextId`. The cookie service treats the missing key as "any", so the extension gets the cookies of every Profile from the database, whether or not any Tab of them is live. An extension that asks later for the `cookies` permission, by an update or as an optional permission, loses its limit if the person allows it, and the question says so.

## Considered options

- **A catalog inside Okapi**, as Firefox for Android has. We rejected it. It would ask Mozilla's API for lists Okapi doesn't need, and addons.mozilla.org's own site already works in a Tab.
- **A separate set of extensions per Profile.** GeckoView can't do it: extensions belong to the runtime, and Okapi has one runtime for every Profile ([ADR 0006](0006-geckoview-as-engine.md)). The gate above is the closest the engine allows.
- **Containers through `userContextId`.** We rejected it. GeckoView sets only the session context, and the engine's extension checks for containers don't cover content scripts.
- **Unsigned extensions.** We rejected them. GeckoView's release builds refuse them, and a signature is what lets Mozilla block a harmful extension later.
- **No automatic updates.** We rejected it. An extension with every site's data needs its security fixes as soon as they are out.

## Consequences

- An extension with the `tabs` permission or access to every site can read what every Profile it works in has open. That weakens the separation between Profiles, so the add dialog and the Extensions panel say it plainly.
- An extension limited to some Profiles stops each time another Profile is shown, and starts again when one of its Profiles is shown. Its background page starts anew, so a password manager may ask to be unlocked again. Showing one of its Profiles reloads the open pages of the Profiles it doesn't work in. The extension's panel says both.
- A limited extension keeps its own storage, which every Profile it works in shares. The limit doesn't reach what the person copies to Android's clipboard, or uBlock Origin's single set of trusted sites when uBlock Origin is left in every Profile.
- Okapi's backup holds the Profiles each extension works in, by the extension's id. A replace takes them, and a merge leaves them as they are.
- Okapi contacts addons.mozilla.org for installs the person starts and for the daily update check, and an extension's own update server when it names one. None of them is ours, in line with [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md). The privacy policy says what they receive.
- Each extension's own network traffic is its developer's. The add dialog shows what the extension says it sends its developer, from Firefox's data collection permissions.
- Okapi's backup holds no extensions or their data. People add them again after an import, and a limit from the backup applies again.
- uBlock Origin is installed by default, and nothing else is ([ADR 0008](0008-ublock-origin-as-content-blocker.md)).
