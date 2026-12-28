---
status: accepted
---

# Install Okapi's new versions from GitHub, when the person turns it on

Okapi ships its own engine, so a person runs Mozilla's security fixes only once they install a newer Okapi ([ADR 0006](0006-geckoview-as-engine.md)). With "Check for new versions" on, Okapi says within a day that a version is out ([ADR 0016](0016-check-for-new-versions-on-request.md)), but the person still has to open GitHub, download 105 MB and install it by hand. Firefox and Brave for Android get the same fix through the Play Store without a step from the person. Okapi isn't in a store yet ([#31](https://github.com/cylim/android-browser/issues/31)).

The maintainer decided on 2026-12-28 that Okapi may download and install its own new versions: off until the person turns it on, only in the version from GitHub, and never in a Google Play build.

## Decision

Settings → About has "Install new versions" under "Check for new versions", off until the person turns it on. The one-time offer "Hear of new versions?" has a third answer, "Check and install", which turns on both. Installing needs the check: turning on "Install new versions" turns the check on, and turning the check off turns installing off.

While it is on and the release list names a newer version with a file for this build:

- Okapi downloads it by itself only on an unmetered network, after a check, while the window is in use. On any network, About and the bar at start offer "Download".
- About shows the download's progress, with "Cancel". Once the file is downloaded and checked, About and the bar say "Okapi 0.2.0 is ready to install." with "Install".
- "Install" hands the file to Android's `PackageInstaller`, with `USER_ACTION_REQUIRED` from Android 12, so Android always asks the person. Nothing installs without that answer. Android keeps Okapi's data across the update.
- While Android doesn't yet let Okapi install apps (`canRequestPackageInstalls()`), Okapi first says what Android asks next and why, with "Continue" and "Cancel". Android then shows its own screen for that permission, and then its install question.

Every way it ends says what happened, in About:

| What happened | What About says | What is kept |
| --- | --- | --- |
| The connection dropped, or the file came cut short | "The download of Okapi 0.2.0 stopped. Check the connection and try again." with "Try again" | nothing |
| The device has too little room | "Okapi 0.2.0 needs 260 MB free on the device." with "Try again" | a file that was ready waits |
| The file fails one of Okapi's checks | "The file downloaded for Okapi 0.2.0 isn't a newer Okapi signed with this one's key, so Okapi deleted it without installing it." with "Get the newest version" | nothing |
| The person says no in Android's dialog | "Okapi 0.2.0 wasn't installed, and its download was deleted." with "Try again" | nothing |
| Android refuses the file | "Android couldn't install Okapi 0.2.0, and its download was deleted." | nothing |
| Android ended Okapi mid-way | At the next start: a cut download is deleted, and a session not yet handed to Android is abandoned | a file that was ready waits |

By itself, Okapi tries a failed version again a day later, and never takes again a version that the person refused, cancelled, or that failed a check. A tap always tries again.

### Only the GitHub build

`-PplayStore` makes the Google Play build. It leaves out `src/selfupdate`, which holds the installer and the manifest that asks for `REQUEST_INSTALL_PACKAGES`, and takes `src/play`, whose `appUpdater` returns null. That build only says that a version is out, as before. The default build, its task names and its APK paths stay as they are. CI builds both release APKs and `check-apk-installer.sh` fails the GitHub one without the permission or the session code, and the Play one with either.

A copy that a store or an updater app installed is left to it: Okapi reads `InstallSourceInfo` (the installer, and from Android 14 the update owner) and, for Google Play, F-Droid, Droid-ify, Neo Store, Obtainium, Aurora Store, Accrescent, Galaxy Store, AppGallery or the Amazon Appstore, About says "F-Droid installed this copy of Okapi and brings its new versions, so Okapi doesn't install them itself." in place of the switch.

### What an attacker can't do

The attacker may control the network, the release list, the file, a redirect, the file on disk while it waits, or another app on the device. Each line below says what Okapi checks and what that check adds to Android's own.

- **The repository and the file name are fixed.** Okapi downloads `https://github.com/cylim/android-browser/releases/download/v<version>/okapi-arm64-v8a.apk`, built from the three numbers the release list named. The asset name comes from the build's ABI (`BuildConfig.UPDATE_ASSET`). No address in the release list is used.
- **The connection goes through the engine**, with Mozilla's certificate checks, Secure DNS, no cookies, no cache, the user agent `Okapi` and the language `en` (`SelfUpdater.engineFetch`). The engine follows no redirect: Okapi follows at most 3 itself, only over `https` and only to `github.com`, `objects.githubusercontent.com` and `release-assets.githubusercontent.com` (`UpdateDownload`).
- **The size is bounded.** Okapi reads no more bytes than the release list's `size` for the file, and never more than 300 MB, whether or not the server sends a `Content-Length`. A file shorter than the list's size is a dropped download.
- **The digest is checked where GitHub gives one.** GitHub's release list names each file's SHA-256 (`digest`) for files uploaded since mid-2025. A file whose bytes don't match is deleted. The digest comes from the same GitHub as the file, so it guards against a changed file on GitHub's file hosts, not against a changed release.
- **Okapi checks the file itself before it offers it** (`UpdateVerdict`), as Android's parser reads it (`getPackageArchiveInfo` with `GET_SIGNING_CERTIFICATES`, which verifies the signature):
  - the same application ID. Android checks it again at install.
  - signed by the certificate this copy is signed with, or by a key that this copy's key rotated to, with proof of rotation (APK Signature Scheme v3). Android checks the signature again at install. Okapi's check adds that a key this copy rotated away from isn't taken back, which Android allows when the lineage grants it.
  - a higher version code. Android refuses a lower one, and Okapi's check adds that the same version isn't installed again.
  - a minimum Android this device meets. Android's parser already refuses most such files.
  - not debuggable, unless this copy is a debug build. Android would install a debuggable update, and then anyone with USB debugging on the device could attach a debugger to Okapi and read its Profiles' data with `run-as`.
- **The bytes Android installs are the ones checked.** The file waits in `noBackupFilesDir`, which no other app can write. Before the install Okapi compares its SHA-256 with the one taken when it was checked after the download, writes it into the installer session, then reads the session back and compares that SHA-256 too (`SelfUpdater.stage`). A file changed while it waited, or a session that holds other bytes, goes no further.
- **No component another app can drive.** The installer's result goes to `InstallResultReceiver`, which isn't exported. Its `PendingIntent` names that class and this package. It is mutable because the installer writes the status into it, which Android 12 and later require. That is the narrowest the API allows. The receiver acts only on the session this copy committed.
- **Nothing is kept** once a version is installed, refused, or fails: the file and the session go. There is no download loop: see the table above.

## Consequences

- With both switches on, a person on Wi-Fi gets a new version within a day of its release and installs it with two taps: "Install", then Android's "Update".
- The request tells GitHub only which file is downloaded, from the device's IP address, with the same headers for everyone. The privacy policy, SPEC, SECURITY.md, the data safety answers and the store listing say so.
- The trust in a new version rests on the signing key, as with any APK install. Whoever holds the key and the GitHub account can ship an update that Okapi offers. A stolen GitHub account alone can't, because the signature check fails.
- The Google Play build has none of this, so Google's policy on apps that install other apps doesn't apply to it.
- `SelfUpdateTest` checks each refusal with APKs that `makeUpdateTestApks` makes and signs at build time with the debug key, a key it rotated to and a stranger's key, all thrown away after the build. `UpdateDownloadTest` and `UpdateVerdictTest` check the download's limits and each rule of the verdict.
