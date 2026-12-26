---
status: proposed
---

# Web Authentication stays off until GeckoView reaches the Credential Manager without Google's library

This amends [ADR 0006](0006-geckoview-as-engine.md), which said passkeys would go through Android's Credential Manager once a provider approves Okapi. GeckoView 162 can't get there in Okapi's build, and trying ended the app.

## What GeckoView 162 does

Read from the GeckoView 162 AAR with `javap` (`org.mozilla.geckoview.WebAuthnTokenManager`, `org.mozilla.gecko.WebAuthnCredentialManager`):

- Gecko hands every Web Authentication request to `WebAuthnTokenManager.webAuthnMakeCredential` or `webAuthnGetAssertion`.
- That class's static initializer builds an array of `com.google.android.gms.fido.fido2.api.common.Algorithm` values. That class comes from Google's `play-services-fido`, which the build leaves out ([ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md)). So the class can't load at all.
- From Android 14, a new passkey goes first to `WebAuthnCredentialManager.makeCredential`, which uses Android's own `android.credentials.CredentialManager` with `setOrigin` and no Google code. It falls back to Google's library when Android answers `NOT_SUPPORTED_ERR`. A sign-in first asks Google's library whether it holds a credential (`hasCredentialInGMS`, through `Fido.getFido2PrivilegedApiClient`), and only then goes to `prepareGetCredential` and `getCredential`. Before Android 14, every request goes to Google's library.
- So even the path through Android's Credential Manager starts inside a class that needs Google's library.

On the phone emulator (Android 17), a page that called `navigator.credentials.create` ended Okapi's whole process: `NoClassDefFoundError: Failed resolution of: [Lcom/google/android/gms/fido/fido2/api/common/Algorithm;` at `WebAuthnTokenManager.<clinit>`, then a SIGSEGV in the Gecko thread. Any site could do it, and every Tab, Private Tabs included, went with it.

## Decision

- Okapi sets the engine preference `security.webauth.webauthn` to false. Pages then see neither `PublicKeyCredential` nor `navigator.credentials`, as in Firefox with that preference off, and a site offers its other sign-ins. `PasskeysTest#aPageFindsNoPasskeysAndTheAppKeepsGoing` proves it and that the app keeps going.
- Security keys go with passkeys: they take the same path.
- It stays off until a GeckoView release reaches `android.credentials.CredentialManager` without loading Google's classes first, on Android 14 and later. Then Okapi declares `android.permission.CREDENTIAL_MANAGER_SET_ORIGIN`, the only permission that path needs, since GeckoView calls `setOrigin` and none of the candidate query calls. Android 13 and older have no Credential Manager in the platform. There Okapi keeps Web Authentication off, and the SPEC says so.

## Considered options

- **Ship `play-services-fido`.** Rejected by ADR 0002: a proprietary Google library, and passkeys that need Google Play services on the device.
- **Classes of our own under Google's names.** Okapi would supply `Algorithm`, `EC2Algorithm`, `RSAAlgorithm`, `Fido`, `Fido2PrivilegedApiClient` and the `Task` listeners, so the class loads and each call to Google's library fails at once. It would make the Credential Manager path reachable on Android 14 and later. We rejected it for now. It copies another company's API names and has to match each GeckoView release's use of them, and a mismatch crashes again. A patch to GeckoView that loads Google's classes only when it uses them is the better fix, and it belongs upstream.
- **Leave Web Authentication on.** Rejected: one call from any page ends the app.

## Paths checked again on 2026-12-27

The engine's compiled preferences, read with `strings` from GeckoView 162's `libxul.so`, are `security.webauth.webauthn`, `security.webauth.webauthn_enable_softtoken`, `security.webauth.webauthn_enable_usbtoken` and eight `security.webauthn.*` ones (`ctap2`, `enable_conditional_mediation`, `enable_json_serialization_methods`, `webauthn_enable_android_fido2.residentkey`, `allow_with_certificate_override`, `always_allow_direct_attestation`, `related_origin_requests_mode`, `show_ms_settings_link`). None of them sends a request past `WebAuthnTokenManager`:

- **`webauthn_enable_softtoken`** turns on Gecko's software token for tests. Its keys live in memory, it asks the person nothing, and a restart loses every passkey made with it. Rejected: a site would hold a credential that no lock guards and that disappears. Not tried on a device.
- **`webauthn_enable_usbtoken`** and the `security.webauthn.*` preferences shape requests that still go to `WebAuthnTokenManager` on Android. They don't avoid its static initializer.
- **A GeckoView build of our own** with `SUPPORTED_ALGORITHMS` built on first use, and `hasCredentialInGMS` skipped when Google's classes are absent, would reach the Credential Manager on Android 14 and later. A rewrite of those two methods in the AAR at build time does the same. Both have the cost of the stub classes above: each GeckoView release needs the patch again, and a mismatch crashes again. Mozilla's own build of these classes is the place for that patch.
- **Okapi's own Web Authentication client,** missed in the first version of this ADR. The built-in extension would define `navigator.credentials.create` and `get` in each page, pass the request to the app with the origin the engine reports for that page, and the app would call `android.credentials.CredentialManager` with `setOrigin` itself. It needs no Google class and no change to GeckoView. Rejected for now: Okapi would own the checks the engine does today, which are the relying party id against the page's registrable domain, frames from another site, `clientDataJSON` built from the real origin, and pages that replace the functions before Okapi does. A mistake there lets one site use another site's passkey. It is the path to take if Mozilla's classes don't change, as its own ADR with its own tests.

So no path reaches passkeys today without Google's classes, a patched engine or a client of Okapi's own. The decision stands, and the page learns at once that there are no passkeys: `PasskeysTest#aPageFindsNoPasskeysAndTheAppKeepsGoing` checks in the page's first script that `PublicKeyCredential` is undefined and `navigator` has no `credentials`, so `isUserVerifyingPlatformAuthenticatorAvailable` and conditional mediation are absent too.

## Which password managers would let Okapi in

Once GeckoView reaches the Credential Manager, each provider decides whether to trust Okapi as a browser that may name a site's origin. Checked at each provider's own sources on 2026-12-26:

- **Bitwarden** (open source, [bitwarden/android](https://github.com/bitwarden/android)). It keeps three lists: Google's, a community list of browsers by package name and release certificate, and the browsers the person trusted. An unknown browser's first request shows "Trust", and the person can add it themselves. A browser re-signed with another key gets no "Trust" button ([issue 7236](https://github.com/bitwarden/android/issues/7236)). Joining the community list takes a pull request with Okapi's release certificate fingerprint and a video of passkeys working ([pull request 4189](https://github.com/bitwarden/android/pull/4189)).
- **KeePassDX** (open source, [Kunzisoft/KeePassDX](https://github.com/Kunzisoft/KeePassDX/wiki/Passkeys)). The person picks trusted browsers in Settings, Form filling, Privileged apps. The list shows only browsers it recognizes, and an unlisted one needs its application id added in KeePassDX's code ([issue 2829](https://github.com/Kunzisoft/KeePassDX/issues/2829)).
- **Google Password Manager.** It trusts only browsers on Google's own list of privileged apps, by package name and release certificate. Getting on it takes Google's approval and Okapi's release certificate, which doesn't exist yet ([#31](https://github.com/cylim/android-browser/issues/31)).
- **Others, 1Password among them,** weren't checked. 1Password's app isn't open source, so only its makers can say.

So with a release certificate, Bitwarden and KeePassDX let a person trust Okapi themselves. Google Password Manager needs Google's approval.

## Consequences

- No page can end the app through Web Authentication.
- Okapi has no passkeys and no security keys. A site that offers only passkeys can't be signed in to in Okapi. The website's list of gaps says so ([#36](https://github.com/cylim/android-browser/issues/36)).
- Each GeckoView upgrade needs a check of `WebAuthnTokenManager`'s static initializer, by `javap`, before this preference goes.
