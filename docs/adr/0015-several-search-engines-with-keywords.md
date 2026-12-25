---
status: proposed
---

# Several search engines of the person's own, with keywords

Supersedes the single "Your own…" engine of [ADR 0010](0010-more-search-engines-and-your-own.md). Settings → Search engine lists the built-in engines, then any number of the person's own, and "Add a search engine…". Each engine has a keyword. Typed first in the address field with a space after it, the keyword searches that engine once: `k red pandas` searches Kagi when `k` is Kagi's keyword. While a search is typed without a keyword, the suggestions end with "Search this time with", a row of every other engine, so one tap searches it there.

## How it works

- The built-in engines' keywords start with `@`, as in Firefox: `@google`, `@bing`, `@ddg`, `@brave`, `@startpage`, `@ecosia`, `@qwant`. The person's own keyword is one word of at most 20 characters, without `@` at the start, and no two engines share one, in any case. A blank keyword is the name of the site, `kagi` for `kagi.com` and `wikipedia` for `en.wikipedia.org`, as is the keyword of an engine kept from before keywords. Such a word can begin a search, so the chosen engine's own keyword is a word of the search: with Kagi chosen, `kagi pricing` searches Kagi for both words.
- An engine of the person's own can have a suggestions address, in the OpenSearch suggestions format, with `%s` where the typed text goes. It must be `https` and on the same site as the search address (`searx.example.org` and `suggest.example.org` share `example.org`), so typed text goes to no server the person didn't already search on. Without one, the engine is asked for no suggestions, as before.
- With a keyword typed, suggestions come only from that engine, for the text after the keyword, under the same rules as for the chosen engine: never for an address, text shaped like credentials, or text with an early colon, never from a Private Tab, and never with Search suggestions off. Text shaped like credentials after a keyword goes to no engine, on Go either.
- Settings keep the engines as a JSON list beside the chosen engine's key. A backup carries the list as `customSearches`. An older Okapi ignores the list and reads the chosen engine as before, and a newer one reads an older backup's single address as one engine of the person's own.
- Deleting the chosen engine chooses Google.

## Considered options

- **Keywords without `@` for the built-in engines** (`g`, `b`). Left out: they would take common words from searches. `bing maps` would search Bing for "maps".
- **Suggestions from any site the person names.** Left out: a typo or a copied address could send every keystroke to a tracker. Every real engine we checked, Kagi and SearXNG among them, answers suggestions on its own site.
- **Taking engines from the pages a site offers (OpenSearch discovery).** Left out for now: it needs the engine to read each page's links, and a list the person fills in covers the engines people ask for.

## Consequences

- Typed text can reach a server of the person's choosing while they type, once they give it a suggestions address. The privacy policy says so.
- A search suggestion that starts with a word that is someone's keyword still goes to the chosen engine. Only text the person typed is read for a keyword.
