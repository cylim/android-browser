---
status: proposed
---

# Translate pages on the device with the engine's translations

Okapi translates a page with GeckoView's own translations (`TranslationsController`): Mozilla's Bergamot engine runs in the engine's process, on the device, with Mozilla's language models. The page's text never leaves the device. The models download from Mozilla only when the person asks for a translation, after Okapi has shown their size, or when they tap Download in Settings → Translations.

## How it works

- The engine finds the page's language on the device, from its `lang` and its text (CLD2), and tells each page session through `SessionTranslation.Delegate`. It offers a translation once for each site while the app runs, when the page's language isn't the person's. Okapi shows that offer as a bar over the page.
- Translate asks `RuntimeTranslation.checkPairDownloadSize` first. When the models for the two languages are on the device, the page is translated at once. Otherwise a dialog shows the languages and the size, about 23 MB for French to English, and nothing downloads before the person taps Translate there.
- The engine downloads the models and the translator's WebAssembly as Remote Settings attachments from `firefox-settings-attachments.cdn.mozilla.net`, which it already contacts for its security lists. Mozilla signs them, and the engine checks the signature.
- The models belong to the engine, so every Profile and Private Tabs use the same ones. Settings → Translations lists each language with its size, and downloads or deletes it. "Delete all" also takes the models a translation downloaded for one direction only.
- The list of languages comes from Remote Settings' `translations-models-v2` collection. The engine already reads it for every page it loads, since GeckoView turns translations on by default, so Okapi adds no request there.

## Considered options

- **A translation service online, such as Google's or DeepL's.** We rejected it. It would send the page's text, which may be a signed-in page's, to a company, and [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) keeps Okapi off such services.
- **Download the models without asking.** We rejected it. 23 to 67 MB for each language is a cost the person should see first, on a metered connection above all.
- **Turn the engine's translations off.** That removes the feature, and the request for the list of languages with it. Firefox, Chrome and Brave translate pages, and people who travel or read in several languages use it.

## Consequences

- Mozilla's attachment server learns, from the files it is asked for, which languages the person translates, with their IP address. It learns nothing of the pages. The privacy policy says so.
- The engine keeps the models in its own storage, outside any Profile's. Deleting a Profile or clearing its data leaves them; Settings → Translations deletes them.
- The engine remembers the last three languages translated to, for all Profiles, in its preferences. That holds a language code only, never a page or a site.
- "Never translate <site>" is Okapi's own Site setting, kept per Profile and carried by a backup, not the engine's site permission, which GeckoView 162 can't list or clear with the Profile. A language ticked "Always translate" is still translated on such a site, as SPEC says.
- A translation on a device without WebAssembly SIMD can't run. The engine says so, and Okapi shows that instead of the languages.
