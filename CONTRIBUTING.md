# Contributing to Okapi

Okapi is a browser by JRNY. Thank you for helping. This project is built in public, and contributions of every size are welcome: bug reports, ideas, documentation and code.

By taking part you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md).

## Before you start

- Read [SPEC.md](docs/SPEC.md) for what v1 does and [ROADMAP.md](docs/ROADMAP.md) for what comes next.
- Use the words in [GLOSSARY.md](GLOSSARY.md) in code, issues and pull requests. For example, write **Profile**, not "space" or "container", and **Move**, not "transfer".
- For anything larger than a small fix, open an issue first so we can agree on the approach before you write code.

## Security comes first

This is a public repository for a browser that holds people's signed-in sessions.

- **Report vulnerabilities privately.** Follow [SECURITY.md](SECURITY.md). Never use a public issue.
- **Never commit secrets.** That includes keystores (`*.jks`, `*.keystore`), `keystore.properties`, `local.properties`, `.env` files, API keys and tokens. `.gitignore` covers the common cases, but you are still responsible for what you commit.
- **Never commit personal data.** Logs, HAR files, heap dumps (`*.hprof`), screenshots and screen recordings can contain cookies, addresses or account names. Redact them before you attach them to an issue or pull request.
- **No new network services, SDKs or API keys** without an accepted ADR. See [ADR 0002](docs/adr/0002-no-proprietary-dependencies-or-telemetry.md).

### Install the secret-scanning hook

The repository includes a pre-commit hook that runs [gitleaks](https://github.com/gitleaks/gitleaks) on staged changes.

1. Install gitleaks 8.19 or later. See the gitleaks README for install options.
2. Turn on the repository hooks:

   ```sh
   git config core.hooksPath .githooks
   ```

CI runs the same scan on every pull request, so a leak that gets past your machine still blocks the merge. If gitleaks reports a false positive, explain it in your pull request. Don't add an allowlist entry yourself.

## Making a change

1. Fork the repository and create a branch from `main`.
2. Make your change. Keep each pull request focused on one thing.
3. Add or update tests for the behavior you changed.
4. If your change alters a decision recorded in [docs/adr](docs/adr/), or makes a new hard-to-reverse one, add an ADR in the same pull request.
5. If you introduce or redefine a project term, update [GLOSSARY.md](GLOSSARY.md).
6. Open a pull request and complete the template.

`main` is protected. Every change, including the maintainer's, goes through a pull request and needs CI to pass.

## Development setup

You need:

- JDK 21.
- The Android SDK with platform 37.2 (`platforms;android-37.2`), which GeckoView needs.
- Two emulators or devices with Android 10 (API 29) or later: a **phone** and a **tablet**. Every UI change is checked on both, because the app has a different layout for each (the Bottom Bar and the Sidebar). For Android 17 images, create the emulators with Command-line Tools 22 or later. Older `avdmanager` writes `target=android-0` into the emulator's `.ini` file, and the emulator then crashes in a loop:

  ```sh
  sdkmanager --install "system-images;android-37.0;google_apis_playstore;x86_64" "emulator"
  avdmanager create avd -n JRNY_Phone_API_37 -d pixel_7 -k "system-images;android-37.0;google_apis_playstore;x86_64"
  avdmanager create avd -n JRNY_Tablet_API_37 -d pixel_tablet -k "system-images;android-37.0;google_apis_playstore;x86_64"
  ```

The app is the Gradle project in `android/`. Run the commands below from that folder:

```sh
cd android
```

Point Gradle at your SDK. `local.properties` is gitignored:

```sh
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
```

The build includes GeckoView, the browser engine, for one ABI: `x86_64` by default, for emulators. For a phone or tablet, add `-PgeckoAbi=arm64-v8a` to any Gradle command. The first build downloads about 95 MB of GeckoView from Mozilla's Maven repository, and uBlock Origin's 6 MB release file from GitHub, which it checks against the SHA-256 hash in `app/build.gradle.kts`.

Build, lint and run the unit tests, the same as CI:

```sh
./gradlew assembleDebug lintDebug testDebugUnitTest
```

CI also measures which lines the unit tests reach and keeps the report as the `unit-test-coverage` artifact. It is a report: no threshold fails the build. JaCoCo's agent doesn't work with Gradle's configuration cache, so the same report needs it off:

```sh
./gradlew --no-configuration-cache -Pcoverage testDebugUnitTest createDebugUnitTestCoverageReport
```

The report is in `app/build/reports/coverage/test/debug/`. The device tests run without coverage, because it would slow the app they time.

CI also builds the release APK for `arm64-v8a` and checks it with `.github/scripts/check-release-apk.sh`: no debug log call may be left in it, because GeckoView writes page addresses to them.

Gradle checks every dependency's PGP signature against the publisher keys that `gradle/verification-metadata.xml` trusts, and the SHA-256 hash of each artifact that comes unsigned. It refuses one that doesn't match. The keys are in `gradle/verification-keyring.keys`, so a build asks no key server. After you change a version, write the keys and hashes again and read the diff:

```sh
./update-verification.sh
```

To update GeckoView or uBlock Origin, follow [docs/engine-releases.md](docs/engine-releases.md).

A device test class that opens the browser window (`patientActivityRule<MainActivity>()`) also has the rule `LeavesTabsAsFound`, which closes the Tabs it opened and removes its bookmarks, so the next class finds the Tabs this one found. A unit test, `DeviceTestsCleanUpTest`, fails for a class without it. `RestartSignInTest` is the one exception: it leaves its Profiles for its second run, in a new process.

A device test that uses Compose takes its rule from `PatientComposeRule.kt`: `patientActivityRule`, `patientComposeRule` or `patientEmptyComposeRule`. Its `onNode` waits up to a second for the node, since a slow machine can show a window before it lays it out. Its waits also ask for a frame when Compose holds a layout that no frame is coming for. The rules are Compose's `v2` ones, which keep the window's work on the main thread, as the app does. The older ones can go on composing on a background thread after a `withContext`. For Back and the keyboard, call `pressBack` and `closeKeyboard` of `FocusedWindow.kt`, which wait until the window on top has the focus. For a button that takes no tap for a moment (`ArmedButton`), call `tapArmed` from the same file. `DeviceTestsCleanUpTest` fails for a test that uses Compose's own rule or calls Espresso for these.

Install the app and run the device tests on the phone, then on the tablet. CI does the same on every pull request that changes `android/`, and on Android 10 too: it builds the APKs once and runs each device's tests in 6 shards, each on an emulator of its own, with `.github/scripts/run-device-shard.sh`. The runner hands each test method to one shard by its name (`numShards`, `shardIndex`). Run them on **one** device at a time: without `ANDROID_SERIAL`, `installDebug` and `connectedDebugAndroidTest` use every connected device and emulator.

```sh
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
ANDROID_SERIAL=<serial> ./gradlew connectedDebugAndroidTest
```

`AccessibilityChecksTest` runs Google's open-source Accessibility Test Framework over every screen of the app, with a visit, a bookmark in a Folder, a running and a failed download, a Site Rule and uBlock Origin in it: the window, the page menu, the Tab Overview in list and grid, the Profile list and editor, each panel, each Settings dialog, Site Rules and Link Wrappers with their editors, and the backup's password and import dialogs. It walks them at normal and 200% text, in dark theme, and in Arabic at 200% text. It checks touch target size, labels, contrast and the rest the framework knows, and names the view that fails. With ten Tabs open, lists scroll: a row that the list's edge cuts is checked once it scrolls into view, and a control just above the list, which Compose reports cut by that row, is measured by its own size. Run it on the phone for the Bottom Bar layout and on the tablet for the Sidebar layout. It runs on Android 14 and later, and is skipped on older versions. The framework is a test dependency only. It isn't in the app. `CustomTabTest` and `WebAppTest` run the same checks on a Custom Tab, its menu and its find bar, and on a web app's window.

### The sign-in test site

`android/signin-site` is a small sign-in site with made-up Accounts, for checking that each Profile keeps its own Account. One server on 127.0.0.1 answers three sites: `app.localhost` and `forum.localhost`, which you sign in to, and `accounts.localhost`, the identity provider both use. GeckoView sends every `*.localhost` name to 127.0.0.1 and treats each one as a separate site and a secure origin, so the site needs no certificate.

The device tests in `app.jrny.browser.signin` start the site themselves. To sign in by hand in Okapi on a device or an emulator:

1. From `android/`, start the site. It listens on port 8790 until you stop it with Ctrl+C:

   ```sh
   ./gradlew :signin-site:run
   ```

   For another port, add `--args=<port>`.

2. Let the device reach the port on your machine:

   ```sh
   adb -s <serial> reverse tcp:8790 tcp:8790
   ```

3. In Okapi, open `http://app.localhost:8790/`. Its status page says which Account each cookie, token store and HTTP sign-in holds, and links to every way of signing in. Open the same address in another Profile or a Private Tab and sign in as another Account.

The Accounts are `ana`, `ben`, `cleo`, `dev`, `eli` and `fay`. Each password is the username followed by `-password`, such as `ana-password`. The two-step code is `246810`.

A device test can't outlive its own process, so the check that Profiles stay signed in after Android ends the app takes two runs of the instrumentation. Build the debug and test APKs, then run both:

```sh
./gradlew assembleDebug assembleDebugAndroidTest
./signin-restart-test.sh <serial>
```

The tests that need a certificate authority installed on the device, as a person, their work or their school installs one, run by a script too. It makes the authority with `openssl` for that run only, installs it with `adb root` and removes it after, so it needs an emulator image that allows root, such as Android 12's "Google APIs" image:

```sh
./device-authority-test.sh <serial>
```

### The website

The product website is in `website/`. It needs only Python 3, with no Android tools. [website/README.md](website/README.md) explains how to preview it and how GitHub Pages publishes it. CI skips the Android jobs for a pull request that only changes `website/`, and skips the website job for one that only changes `android/`.

### Translations

Claude, an AI model, translated Okapi from English. No native speaker has checked any language yet, so a translation can be wrong, stiff or too long. Corrections are welcome from anyone who speaks the language:

1. Find the string in English in `android/app/src/main/res/values/strings.xml`, and its translation under the same `name` in the language's folder, such as `values-de/strings.xml`. [docs/translations.md](docs/translations.md) lists the folders.
2. Change only the text between the tags. Keep each placeholder, such as `%1$s` or `%d`, though you may move it. Write `\'` for an apostrophe and `\"` for a straight quote. Use the words for the glossary terms that docs/translations.md gives, and change a term there and in every string of the language together.
3. A string about what Okapi keeps, sends or erases says exactly what the English says, nothing less.
4. From `android/`, run `./gradlew testDebugUnitTest --tests app.jrny.browser.LanguagesTest lintDebug`. It fails on a lost placeholder, a missing plural form or a missing string.
5. Open a pull request that names the language. If you can't make the change yourself, open an issue with the English, the translation and your correction.

To add a language, copy every translatable string into a new `values-<language>/strings.xml`, add the language to `res/xml/locales_config.xml` and to the tables in docs/translations.md, and give `LanguagesTest` its plural forms if it lacks them.

## Licensing of contributions

This project is licensed under the [MIT License](LICENSE). By submitting a contribution you agree that it is licensed under the same terms. No separate agreement or sign-off is needed.
