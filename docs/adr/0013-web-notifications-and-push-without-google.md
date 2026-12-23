---
status: proposed
---

# Web notifications for open pages now, push through UnifiedPush later

Okapi shows a site's notifications as Android notifications while one of the site's pages is open, through GeckoView's `WebNotificationDelegate`. A site asks once, with the Profile's other Site settings, and the Profile's choice is kept for that site. This contacts no service.

Push, a notification from a site whose pages are all closed, needs a push service that wakes the app. Mozilla's push service reaches Android through Google's Firebase Cloud Messaging, which [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) rules out. This ADR proposes UnifiedPush for it, off until the person turns it on, and records what is left to build.

## Notifications for open pages

- A page asks with `Notification.requestPermission()`, which the engine allows only after a tap on the page. Okapi shows its permission dialog, "Let example.com show notifications?", which names the Profile, with "Allow" and "Block". "Allow once" means nothing for notifications that come later, so it isn't offered. Android is asked for `POST_NOTIFICATIONS` only after "Allow".
- The engine keeps the answer in the Profile's own store, since a page reads it without asking (`Notification.permission`). Okapi's Site settings decide: changing or resetting the setting there, "Reset all" and Clear browsing data set the engine's answer too, and a notification from a site the Site settings don't allow is dropped.
- `WebNotification` names no session. Its `origin` carries the session context, `^geckoViewUserContextId=gvctx` and the context's id in hex, and a Profile's context is `jrny-profile-<id>` ([ADR 0004](0004-profile-web-data-is-named-by-profile-id.md)). `NotificationSource` reads the Profile from it, and refuses anything else: a Private Tab's context, private browsing, the default context or a malformed origin.
- A Private Tab is refused at once, and never shows a notification. A locked Profile's notification reads "A site in a locked Profile has a notification": no site, no text, no Profile name. On the lock screen every one reads "A site sent a notification".
- A tap opens the Tab at the page that sent it, or another of the site's Tabs in that Profile, or a new Tab at that page, and the page hears the click. The tap's intent carries only a random key that the running process keeps in memory, so another app can't forge a tap that opens a page in a chosen Profile. Notifications left from an ended process are taken back at the next start.

## Push through UnifiedPush, proposed

UnifiedPush is an open protocol: the person installs a distributor app (ntfy, NextPush, Sunup) that keeps one connection to a server they choose, and apps register with it through broadcasts. Okapi would need no library and no key.

What GeckoView needs, from its API (`WebPushDelegate`, `WebPushController`) and `GeckoViewPushController.sys.mjs`:

1. `onSubscribe(scope, appServerKey)` returns a `WebPushSubscription`: the distributor's endpoint, and a P-256 key pair and a 16-byte auth secret that Okapi makes and keeps. The scope carries the origin attributes, so the Profile is known.
2. A message arrives at Okapi's exported receiver as bytes. Okapi decrypts it (RFC 8291, `aes128gcm`: ECDH with the subscription's key, HKDF with the auth secret, AES-128-GCM) and passes the plain payload to `WebPushController.onPushEvent(scope, data)`. The engine wakes the site's service worker, which shows its notification through the delegate above.
3. `onUnsubscribe` and `onGetSubscription` answer from what Okapi keeps.

The receiver takes untrusted input from any app. It is sound because of the encryption: only a message encrypted to the subscription's own key, with its auth secret, decrypts, and AES-GCM rejects any other. A message for an unknown token, one that fails to decrypt or one over 4 KB is dropped. Registration answers must also come from the distributor the person chose; how the protocol proves that needs checking against its current specification before this is built.

What is left to build:

- A setting, off by default, and a distributor chooser. Without a distributor, `onSubscribe` fails, and sites fall back to notifications for open pages.
- A table for subscriptions: scope, Profile, endpoint, key pair and auth secret. Room with a migration; Backups leave it out, since keys must not leave the device. Deleting a Profile, Clear browsing data and "Block" unsubscribe.
- The decryption, with unit tests on RFC 8291's example message.
- Starting the engine from a broadcast in a process that may not be running, inside Android's 10 seconds for a receiver, which needs `goAsync` and possibly a short foreground service.
- A privacy policy section: the distributor's server learns which sites push to the person, and when, but not what they say.

## Considered options

- **Mozilla's push service.** It wakes Android apps only through Firebase Cloud Messaging, which ADR 0002 rules out.
- **A connection of Okapi's own to Mozilla's push service.** It would keep a socket open in the background, which Android limits and which costs battery, and it still sends Mozilla which sites push to the person.
- **No notifications.** Sites such as web mail and chat rely on them, and Chrome, Firefox and Brave have them.

## Consequences

- Notifications for open pages contact no server. A site's notification text stays on the device, in Android's notifications.
- A site notifies only while one of its pages is open, until push is built.
