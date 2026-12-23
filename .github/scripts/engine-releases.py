#!/usr/bin/env python3
"""Says whether Okapi ships the newest GeckoView and uBlock Origin (docs/engine-releases.md).

Prints one Markdown line for each that is behind, and nothing when both are current. Exits with an
error when a version can't be read, so a changed page never passes for "up to date".
"""
import json
import pathlib
import re
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
GECKOVIEW = "https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/maven-metadata.xml"
UBLOCK = "https://api.github.com/repos/gorhill/uBlock/releases/latest"


def fetch(url: str) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": "release-check"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read().decode()


def find(pattern: str, text: str, what: str) -> str:
    match = re.search(pattern, text)
    if not match:
        sys.exit(f"Could not read {what}")
    return match.group(1)


def behind(shipped: str, newest: str) -> bool:
    def key(version: str) -> list[int]:
        return [int(part) for part in version.split(".")]

    return key(shipped) < key(newest)


def main() -> None:
    catalog = (ROOT / "android/gradle/libs.versions.toml").read_text()
    build = (ROOT / "android/app/build.gradle.kts").read_text()
    checks = [
        (
            "GeckoView",
            find(r'(?m)^geckoview = "([\d.]+)"', catalog, "the GeckoView version Okapi ships"),
            find(r"<release>([\d.]+)</release>", fetch(GECKOVIEW), "the newest GeckoView"),
        ),
        (
            "uBlock Origin",
            find(r'ublockVersion = "([\d.]+)"', build, "the uBlock Origin version Okapi ships"),
            find(r"^([\d.]+)$", json.loads(fetch(UBLOCK))["tag_name"], "the newest uBlock Origin"),
        ),
    ]
    for name, shipped, newest in checks:
        if behind(shipped, newest):
            print(f"- {name}: Okapi ships {shipped}, and {newest} is out.")


if __name__ == "__main__":
    main()
