#!/usr/bin/env python3
"""Lists the strings of one language that a reviewer should read again (docs/translations.md).

Usage, from the repository's root:
    python3 .github/scripts/translation-review.py values-de

Each line is a hint, not an error, so a person decides each one:
- term: the English names a glossary term and the translation has no form of the language's
  word for it. Most are a plural or a case ending the check can't see; a few are a synonym.
- same: the translation is the English. Often right ("Link", "Push"), sometimes forgotten.
- long: a label of up to three English words is over 2.2 times as long, so it may not fit its
  button. The layout gives text room, but a shorter word may read better.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "android/app/src/main/res"
DOC = (ROOT / "docs/translations.md").read_text(encoding="utf-8")
# Longest first, so "Private Tab" is checked before "Tab".
TERMS = ["Private Tab", "Pinned Tab", "Site Rule", "Reading list", "Start Page", "Site settings",
         "Profile", "Tab", "Folder", "Bookmark", "Backup", "Extension"]
KEPT = re.compile(r"Okapi|JRNY|GeckoView|uBlock Origin|UnifiedPush|ntfy|Syncthing|Safe Browsing|https?|%\d\$[sd]|Android|QR|PDF|DNS|OK")


def words_by_language() -> dict:
    """Each language's word for each term, from the tables in docs/translations.md."""
    words: dict = {}
    for table in re.findall(r"(^\| Language \|.*?)(?:\n\n|\Z)", DOC, re.S | re.M):
        rows = [[c.strip() for c in r.strip().strip("|").split("|")] for r in table.splitlines() if not r.startswith("|---")]
        head = rows[0]
        for row in rows[1:]:
            for name, word in zip(head, row):
                if name not in ("Language", "Folder"):
                    words.setdefault(row[0], {})[name] = word
    return words


def strings(path: Path) -> dict:
    return {e.get("name"): "".join(e.itertext()) for e in ET.parse(path).getroot() if e.tag == "string" and e.get("translatable") != "false"}


def has(word: str, text: str) -> bool:
    """Whether [text] has a form of [word], roughly: the start of one of its words that plurals
    and case endings keep. Arabic writes the article onto the noun, so any of its words will do."""
    text = text.lower()
    for part in word.lower().split():
        if len(part) < 2:
            continue
        # Latin and Cyrillic words change their ending; others are matched whole.
        keep = max(3, len(part) - 3) if all(c.isascii() or 0xC0 <= ord(c) < 0x530 or 0x1E00 <= ord(c) < 0x1F00 for c in part) else len(part)
        if part[:keep] in text:
            return True
    return False


def main(folder: str) -> None:
    language = dict((f, name.strip()) for name, f in re.findall(r"^\| ([^|]+) \| `(values-[^`]+)` \|", DOC, re.M)).get(folder)
    if language is None:
        sys.exit(f"{folder} isn't in docs/translations.md")
    words = words_by_language().get(language, {})
    english = strings(RES / "values/strings.xml")
    for name, text in strings(RES / folder / "strings.xml").items():
        source = english.get(name, "")
        for term in TERMS:
            if re.search(rf"\b{term}s?\b", source) and term in words:
                if not has(words[term], text):
                    print(f"term {name}: {term} is {words[term]!r} | {text}")
                break
        if text == source and len(KEPT.sub("", source).strip(" .,:()·%")) > 3:
            print(f"same {name}: {text}")
        if len(source.split()) <= 3 and len(text) > 2.2 * max(len(source), 6):
            print(f"long {name}: {source!r} -> {text!r}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
