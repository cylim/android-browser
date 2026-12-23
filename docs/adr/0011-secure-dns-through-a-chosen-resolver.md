---
status: proposed
---

# Secure DNS through a resolver the person chooses, off by default

Settings → "Secure DNS" lets the person send the engine's DNS lookups over https (DNS over HTTPS) to a resolver they choose: Cloudflare, Quad9, NextDNS, or any `https` address they type. It is off by default. With "Only use secure DNS" ticked, pages load only through that resolver. Otherwise the network's own resolver answers when the chosen one fails.

## How it works

- GeckoView does the lookups itself (`GeckoRuntimeSettings.setTrustedRecursiveResolverUri` and `setTrustedRecursiveResolverMode`): mode 2, the chosen resolver first, or mode 3, only the chosen resolver. Off is mode 0, and the engine never contacts a resolver.
- The setting belongs to the app, like the engine it sets: one resolver for every Profile, and for Private Tabs.
- The providers are three that publish a no-logging policy. Cloudflare's and NextDNS's addresses are the ones Firefox uses under Mozilla's resolver agreements. Quad9 is a non-profit resolver.

## Considered options

- **On by default, as Firefox does in some countries.** We rejected it. It sends every host the person looks up to a company they didn't choose, and [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) keeps new services off until the person turns them on.
- **Only a custom address.** We rejected it. Most people don't know a resolver's address, and the three providers cover the common choice.
- **Android's Private DNS.** It already works for every app, Okapi included, when the person sets it in Android's settings. Okapi's own setting adds a resolver for the browser alone, and the strict mode, on devices where the person can't or won't change Android's.

## Consequences

- The resolver the person chooses learns every host they look up, in every Profile. The dialog says so, and the privacy policy names the providers.
- With "Only use secure DNS", a captive portal's sign-in page or a name only the local network knows may not load until the person turns it off.
- No service is contacted until the person chooses one, so this needs no change to what Okapi sends by default.
