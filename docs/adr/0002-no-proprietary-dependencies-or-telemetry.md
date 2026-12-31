---
status: accepted
---

# No proprietary dependencies, telemetry or API keys

Okapi, a browser by JRNY, ships no analytics, crash-reporting SDKs, Google Play Services, Firebase, or any service that needs an API key. A browser sees everything a person does online. In a public repository, any key or secret the app needs is a key we might leak. With no secret, there is nothing to leak. This also keeps the app eligible for F-Droid. Crash reports come from people who open a GitHub issue and paste a log they have reviewed.

## Consequences

- Release signing keys exist only in encrypted GitHub Actions secrets and on the maintainer's machine. They are never in the repository.
- Any future feature that needs a hosted service (for example, sync) needs a new ADR.
- Safe Browsing is not affected. It is built into GeckoView, with Mozilla's own key for Google's lists, so the app needs no key of its own ([ADR 0006](0006-geckoview-as-engine.md)).

## Open question: the Safe Browsing key

GeckoView 162 carries Mozilla's Safe Browsing key in its engine (`MOZ_GOOGLE_SAFEBROWSING_API_KEY` in `AppConstants.sys.mjs`), and the engine asks Google for the lists with it. Okapi adds no key and sends nothing of its own. No one has asked Mozilla or Google whether a browser other than Mozilla's may use that key. If either says no, or the key stops working for Okapi, the lists stop updating for every copy at once.

Until there is an answer:

- Settings says under Safe Browsing when Google's lists haven't updated for over 3 days, counted from the newer of the last update and the first install (SPEC, "Browsing features"). So a key that stops working is seen, not silent.
- A key of Okapi's own would break this ADR's rule, and the engine reads the key into its update and lookup addresses itself (`%GOOGLE_SAFEBROWSING_API_KEY%`), so the full addresses with the key would have to be set as default preferences at each start. That needs a new ADR, and it would put a key in a public repository.
- Google's Web Risk service is the other way, and it is paid and has terms of its own.
- GeckoView declares Google's proprietary `play-services-fido` library for passkeys. The build leaves it out.
