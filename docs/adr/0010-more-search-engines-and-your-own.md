---
status: superseded by [ADR 0015](0015-several-search-engines-with-keywords.md) for the person's own engines
---

# More built-in search engines, and the person's own by its address

Settings → Search engine offers Startpage, Ecosia and Qwant beside Google, Bing, DuckDuckGo and Brave Search, and "Your own…", which takes any `https` search address with `%s` where the query goes, such as Kagi's or a SearXNG server's. Google stays the default.

## How it works

- Each new built-in engine has a search address and an OpenSearch suggestions address, and needs no key or account. Okapi contacts it only once the person chooses it: for searches on Go, and for search suggestions while typing if those are on, with no cookies, as for the other engines.
- The person's own engine gets only searches. Okapi never asks it for suggestions, so what is typed reaches it only on Go. Its address must be `https`, have `%s` once, after the site, and no credentials.
- The choice is stored, and carried by a backup, as one string: a built-in engine's name, or the person's own address. An older Okapi that reads an address it doesn't know falls back to Google.

## Considered options

- **Wikipedia as an engine.** Left out: it searches one site, in one language per address, and Okapi would have to pick the language.
- **Suggestions from the person's own engine,** with a second address. Left out for now: it is one more field to fill in and check, and it sends every keystroke to a server Okapi knows nothing about.
- **Keeping the person's address while a built-in engine is chosen.** Left out: choosing a built-in engine forgets it, and "Your own…" asks for it again.

## Consequences

- Three more services can receive searches and typed text, each only after the person chooses it. None of them is ours, in line with [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md). The privacy policy should name them before release.
- A typo in the person's own address sends searches to the wrong site; the Settings row names the site the address points to ("Your own: kagi.com"), and only `https` is taken.
