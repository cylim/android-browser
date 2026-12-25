"""Fails when a store listing text is longer than Google Play takes (docs/playstore/store-listing.md).

Play counts Unicode characters, line breaks included, and trims the final newline.
"""
import pathlib
import sys

LISTING = pathlib.Path(__file__).resolve().parents[2] / "docs" / "playstore" / "listing" / "en-US"
LIMITS = {
    "title.txt": 30,
    "short-description.txt": 80,
    "full-description.txt": 4000,
    "release-notes/0.1.0.txt": 500,
}

over = []
for name, limit in LIMITS.items():
    length = len((LISTING / name).read_text(encoding="utf-8").rstrip("\n"))
    print(f"{name}: {length} of {limit}")
    if length > limit:
        over.append(name)
if over:
    sys.exit("Longer than Play takes: " + ", ".join(over))
