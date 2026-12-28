---
status: proposed
---

# Check for new versions when the person asks for it

Okapi ships its own engine, so a person runs Mozilla's security fixes only once they install a newer Okapi ([ADR 0006](0006-geckoview-as-engine.md)). When this ADR was written, Okapi didn't update itself, and it isn't in a store yet ([#31](https://github.com/cylim/android-browser/issues/31)). Until now it knew of a newer version only from its engine's age: it read the engine's build date from the app and spoke once the engine was four weeks old. SECURITY.md aims to release within 7 days of a new GeckoView, and within 2 days when attackers already use a hole it fixes. A person who installed from GitHub without Obtainium or a watch on the repository heard nothing for weeks.

[ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) rules out any hosted service that needs a key, and any telemetry. A check for new versions needs no key and sends nothing about the person, but it is a connection Okapi makes by itself, so it needs this decision.

## Decision

Settings → About has "Check for new versions", off until the person turns it on. It sits under Okapi's and the engine's versions, where the engine's age is shown, so it is one tap.

While it is on, and only while the browser window is in use, Okapi asks GitHub's public API for the repository's latest release (`https://api.github.com/repos/cylim/android-browser/releases/latest`):

- At most once a day: the time of the next request is stored before the request goes, so a crash or a second start that day doesn't ask again.
- Never while Android has no network. It asks at the next start once there is one.
- Through the engine's own network stack, as search suggestions do: Mozilla's certificate list checks the connection, and Secure DNS looks the host up. The request carries no cookies (`FETCH_FLAGS_ANONYMOUS`), keeps nothing in the cache, follows no redirect, and sends the user agent `Okapi` and the language `en`, which are the same for every person. GitHub sees the device's IP address.
- When GitHub limits the requests (403 or 429), Okapi waits as long as its `Retry-After` says, at least a day and at most a week. No release yet (404) is an answer: nothing newer. Any other answer, one over 256 KB, or one that isn't a release with a version of three numbers, changes nothing.
- From the answer Okapi keeps and shows only the version's three numbers, and whether the release notes name a GeckoView built after the one in this app. Release notes name it with its Maven version, such as `GeckoView 162.0.20261218144139` ([engine-releases.md](../engine-releases.md)). "Get the newest version" always opens the fixed address of the latest release on GitHub, never an address from the answer.

When a newer version is out, About says "Okapi 0.2.0 is out, with a newer engine and its security fixes." or "Okapi 0.2.0 is out.", and a bar at start says the same until the person dismisses it for that version. The check itself downloads and installs nothing. [ADR 0020](0020-install-new-versions-from-github.md) adds "Install new versions", a separate choice in the GitHub build, which downloads the version the check names. From the answer it also keeps the size and SHA-256 that GitHub gives for the file that fits this build, and nothing else.

An answer that names no newer version doesn't hide the engine-age notice: someone who opens Okapi daily would otherwise get a fresh answer each day and never hear that the engine is old. With the check or without it, the engine-age notice comes at 22 days now: Mozilla's longest gap between two release builds since 2022 is 21.01 days (`EngineAge.kt` gives the arithmetic).

## Consequences

- With the check on, a person hears of a new version within a day of its release while they use Okapi.
- GitHub learns that some Okapi asked for its latest release from an IP address, once a day. Nothing ties two requests together beyond that address.
- The check reads only GitHub's answer for this repository. If the repository moves, the redirect isn't followed, and the check stops saying anything until a new version changes the address.
- A hostile answer can at most claim a newer version that doesn't exist, which the person sees on GitHub when they tap. With "Install new versions" on, it can also make Okapi download a file from the fixed address of that version, which fails Okapi's checks unless it is a newer Okapi signed with this copy's key ([ADR 0020](0020-install-new-versions-from-github.md)).
- The privacy policy, SPEC and SECURITY.md name the connection.
