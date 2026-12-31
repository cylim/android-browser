---
status: proposed
---

# Web notifications, and push through UnifiedPush

Okapi shows a site's notifications as Android notifications while one of the site's pages is open, through GeckoView's `WebNotificationDelegate`. A site asks once, with the Profile's other Site settings, and the Profile's choice is kept for that site. This contacts no service.

Push, a notification from a site whose pages are all closed, needs a push service that wakes the app. Mozilla's push service reaches Android through Google's Firebase Cloud Messaging, which [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) rules out. This ADR proposes UnifiedPush for it, off until the person turns it on, and records how it is built.

## Notifications for open pages

- A page asks with `Notification.requestPermission()`, which the engine allows only after a tap on the page. Okapi shows its permission dialog, "Let example.com show notifications?", which names the Profile, with "Allow" and "Block". "Allow once" means nothing for notifications that come later, so it isn't offered. Android is asked for `POST_NOTIFICATIONS` only after "Allow".
- The engine keeps the answer in the Profile's own store, since a page reads it without asking (`Notification.permission`). Okapi's Site settings decide: changing or resetting the setting there, "Reset all" and Clear browsing data set the engine's answer too, and a notification from a site the Site settings don't allow is dropped.
- `WebNotification` names no session. Its `origin` carries the session context, `^geckoViewUserContextId=gvctx` and the context's id in hex, and a Profile's context is `jrny-profile-<id>` ([ADR 0004](0004-profile-web-data-is-named-by-profile-id.md)). `NotificationSource` reads the Profile from it, and refuses anything else: a Private Tab's context, private browsing, the default context or a malformed origin.
- A Private Tab is refused at once, and never shows a notification. A locked Profile's notification reads "A site in a locked Profile has a notification": no site, no text, no Profile name. On the lock screen every one reads "A site sent a notification".
- A tap opens the Tab at the page that sent it, or another of the site's Tabs in that Profile, or a new Tab at that page, and the page hears the click. The tap's intent carries only a random key that the running process keeps in memory, so another app can't forge a tap that opens a page in a chosen Profile. Notifications left from an ended process are taken back at the next start.

## Push through UnifiedPush

UnifiedPush is an open protocol: the person installs a distributor app (ntfy, NextPush, Sunup) that keeps one connection to a server they choose, and apps register with it through broadcasts. Okapi needs no library and no key. It follows the Android protocol as of version AND_3 (https://unifiedpush.org/developers/spec/android/). SPEC, "Push", says what the person sees.

What GeckoView gives, from its API (`WebPushDelegate`, `WebPushController`) and `GeckoViewPush.sys.mjs` and `GeckoViewPushController.sys.mjs` in GeckoView 162:

1. `onSubscribe(scope, appServerKey)` asks for a `WebPushSubscription`: the endpoint, a P-256 public key and a 16-byte auth secret. The scope carries the origin attributes, so the Profile is known, and a Private Tab's or private browsing's scope names none.
2. `onPushEvent(scope, data)` wakes the service worker with `data`. The engine checks the site's notification permission and passes `data` on as it is: it decrypts nothing (`notifyPushWithData`). So Okapi decrypts, with RFC 8291 (`aes128gcm`: ECDH with the subscription's key, HKDF with the auth secret, AES-128-GCM), using Android's own `javax.crypto`. `PushCryptoTest` decrypts RFC 8291's example message.
3. `onGetSubscription` and `onUnsubscribe` answer from Okapi's table of subscriptions, and `onSubscriptionChanged(scope)` tells the service worker when its endpoint changed or ended.

How each side knows the other:

- Okapi sends every broadcast only to the chosen distributor's package with the protocol's `pi` extra, an empty immutable `PendingIntent` whose creator Android names, so the distributor knows which app registers. Okapi runs on Android 12, where `FLAG_SHARE_IDENTITY` doesn't exist; from Android 14 it shares its identity that way too.
- The protocol gives the distributor's answers no proof of who sent them. Okapi relies on the token: a random UUID per subscription that only Okapi and the chosen distributor know. An answer or message for any other token does nothing. When Android names the sender, from Android 14, it must be the chosen distributor. Before Android 14 Android names no sender, so the token is the only check of who sent a broadcast.
- A message is sound because of the encryption: only one encrypted to the subscription's own key, with its auth secret, decrypts, and AES-GCM rejects any other. A replay of a message the subscription took is dropped by its salt, and limits a minute keep a flood from keeping the engine busy.

Decisions made while building it:

- A message for a Profile with a lock is dropped, not shown as "A site in a locked Profile has a notification" and not kept: waking its service worker would run its code while it is locked.
- The receiver keeps the process with `goAsync` until the notification shows, at most 8 seconds, inside Android's 10. No foreground service or notification of Okapi's own is needed.
- The keys live in the app's database, in its private storage, as Firefox keeps them in its own. Backups and Android's backup leave them out. Android's keystore can hold a P-256 key for ECDH, which would keep the private key out of the database; that is left for later.
- Push is set per device (the distributor) and per Profile (which take push); each site still needs the Profile's permission for notifications.

What is left: a check with a real distributor (ntfy) and a site's real push server on a phone. `PushTest` uses a distributor app of the test APK's own and sends the encrypted message itself.

## Considered options

- **Mozilla's push service.** It wakes Android apps only through Firebase Cloud Messaging, which ADR 0002 rules out.
- **A connection of Okapi's own to Mozilla's push service.** It would keep a socket open in the background, which Android limits and which costs battery, and it still sends Mozilla which sites push to the person.
- **No notifications.** Sites such as web mail and chat rely on them, and Chrome, Firefox and Brave have them.

## Consequences

- Notifications for open pages contact no server. A site's notification text stays on the device, in Android's notifications.
- Without push, a site notifies only while one of its pages is open. With push, the distributor's server learns which sites push to the person and when, but not what they say.
