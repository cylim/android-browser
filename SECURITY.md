# Security policy

Okapi, a browser by JRNY, handles people's signed-in sessions, so we treat security reports as our highest priority.

## Reporting a vulnerability

**Do not open a public issue, discussion or pull request for a security problem.**

Report it privately through GitHub:

1. Go to the repository's [Security tab](https://github.com/cylim/android-browser/security).
2. Select **Report a vulnerability**.
3. Describe the problem, the affected version, and the steps to reproduce it.

You can expect:

- an acknowledgement within 7 days,
- an assessment and a planned fix date within 30 days,
- credit in the release notes, unless you prefer to stay anonymous.

## What is in scope

- Data leaking between Profiles: cookies, storage, history, Tabs or downloads that are visible from another Profile.
- Private Tab data that survives after it should have been discarded.
- Session data that leaves the device, for example through backups or logs.
- Malicious links or apps that make Okapi open content in a Profile the person did not choose.
- Secrets or signing material committed to this repository.
- The in-app updater ("Install new versions"): a file it would install that isn't Okapi's, isn't signed with your copy's key, is older or isn't the file it checked, and a check or download that sends more than SPEC says.
- Extension installs: an extension that installs without the prompt, from a site you didn't allow, or that reaches a Profile you didn't choose for it beyond what SPEC says about extensions.
- Backup and Import backup: a backup file that carries data SPEC says stays out, or an import from someone else's file that changes a Profile, Site Rule, Link Wrapper or site setting without naming it first.
- Sync: data that a synced folder carries to another device or Profile beyond what SPEC lists, or a sync file from a stranger that changes your Profiles unseen.
- Bookmark files: an imported bookmark file that runs script, loads anything or opens a page, and an exported one that holds more than the bookmarks you chose.
- Custom Tabs: an app that opens a page in Okapi and learns more than SPEC says, such as an address, a title or the Profile.
- Local files: a page opened from a file or from another app that reads other files, the app's own data or another Profile's.
- Dependencies: a build that takes a dependency whose signature or hash doesn't match `android/gradle/verification-metadata.xml`.

Bugs in GeckoView or Gecko itself should be reported to [Mozilla](https://www.mozilla.org/security/bug-bounty/) through [Bugzilla](https://bugzilla.mozilla.org/). Bugs in uBlock Origin go to [its own issue tracker](https://github.com/uBlockOrigin/uBlock-issues). Tell us as well if Okapi makes the bug worse, or ships a GeckoView or uBlock Origin with a known security hole.

The website also publishes these steps as [security.txt](website/public/.well-known/security.txt) (RFC 9116).

## What a broken page can reach

Okapi's engine loads each site of each Profile, and of each Private Tab store, in page processes of its own. Each page process is an Android isolated process: it has no access to the app's files and none of its Android permissions. A page that breaks its renderer through a bug in the engine can read the pages, cookies and storage of its own site and store only. To reach another Profile, another site or what the app keeps on disk, it needs a second bug, in the engine's main process or its GPU process, which run as the app. [ADR 0019](docs/adr/0019-site-isolation-in-isolated-processes.md) has the details and what Firefox and Chrome ship. Report such a chain to Mozilla, and to us if Okapi's settings make it easier.

## Safe Browsing's key

Safe Browsing uses the key Mozilla builds into GeckoView to fetch Google's lists. Okapi adds none. Whether Google and Mozilla allow other browsers to use that key is an open question, recorded in [ADR 0002](docs/adr/0002-no-proprietary-dependencies-or-telemetry.md). If they don't, the lists stop updating. Settings then says under Safe Browsing that Google's lists haven't updated for over 3 days. Tell us if you see that line.

## Supported versions

Only the latest release receives security fixes.

Okapi ships its own engine, GeckoView, so it also has to ship Mozilla's fixes. We aim to release each new GeckoView within 7 days, and within 2 days when Mozilla says that attackers already use one of the holes it fixes. The release notes name the GeckoView version and Mozilla's advisories. [docs/engine-releases.md](docs/engine-releases.md) describes the routine, and a daily check opens an issue while the latest release is behind.

Okapi installs a new version only when you turn that on, and Android asks you each time (below). Once the engine in an installed version is more than 22 days old, Okapi says at start, once a week, and in Settings → About that newer versions with security fixes may be out. It reads the engine's build date from the app and asks no server.

To hear of each new version within a day, turn on Settings → About → "Check for new versions". The Start Page offers it once, soon after the install, with "Check" and "Don't check". Someone who answers "Don't check" hears of an old engine only after the 22 days above, and the offer says so before they answer: "Without checks, Okapi tells you of security fixes only once its engine is over 3 weeks old." A shorter wait would speak between most normal releases, which come 4 to 21 days apart. Okapi then asks GitHub for its latest release once a day while you use it, with no cookies and nothing about you or your pages, and says whether the new version has a newer engine. The check downloads nothing ([ADR 0016](docs/adr/0016-check-for-new-versions-on-request.md)).

To get each new version too, turn on Settings → About → "Install new versions", in the version from GitHub ([ADR 0020](docs/adr/0020-install-new-versions-from-github.md)). Okapi then downloads it on Wi-Fi, or on any network when you tap "Download", and Android asks you before it installs it. The request carries no cookies and tells GitHub only which file is downloaded. Before it offers the file, Okapi checks that it is Okapi, signed with the same key as the copy you have, with a higher version code, for your Android version, and not a debug build. It checks the SHA-256 that GitHub gives for the file, and that the bytes Android installs are the ones it checked. Android checks the signature again when it installs. A copy that F-Droid, Obtainium or another store installed is left to that store. The Google Play version has no installer: Google Play updates it.

Other ways to hear of each new version as it comes out:

- On GitHub, choose **Watch**, then **Custom**, then **Releases**.
- Follow the feed <https://github.com/cylim/android-browser/releases.atom>.
- Add the repository to [Obtainium](https://github.com/ImranR98/Obtainium). Each release's APK is named `okapi-arm64-v8a.apk`.

## How fixes are announced

- A fix of a hole in Okapi's own code is published as a [GitHub security advisory](https://github.com/cylim/android-browser/security/advisories) once the release with it is out.
- The notes of a release with security fixes start with a "Security" heading. It names Okapi's advisories, the GeckoView and Firefox versions, and Mozilla's advisory ids (MFSA) that the new engine fixes.
- uBlock Origin updates itself once a day, but a new version runs only from Okapi's next start.
