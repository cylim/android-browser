#!/usr/bin/env python3
"""Says whether the Okapi people can install ships the newest GeckoView and uBlock Origin.

SECURITY.md promises a release within 7 days of a GeckoView release, and within 2 days when
Mozilla says attackers already use a hole it fixes (docs/engine-releases.md). So this compares the
latest published release, not main, and says how many days the newer GeckoView has been out and
which of Mozilla's advisories came after the shipped engine was built. Until there is a release,
it compares main.

Prints the issue's title on the first line and its body after it, and nothing when Okapi is
current. Exits with an error when a version can't be read, so a changed page never passes for
"up to date".
"""
from __future__ import annotations

import base64
import datetime
import email.utils
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
CATALOG = "android/gradle/libs.versions.toml"
BUILD = "android/app/build.gradle.kts"
MAVEN = "https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a"
UBLOCK = "https://api.github.com/repos/gorhill/uBlock/releases/latest"
ADVISORIES = "https://api.github.com/repos/mozilla/foundation-security-advisories/contents/announce"

TITLE = "Okapi ships an outdated engine or content blocker"
TITLE_IN_THE_WILD = TITLE + ": attackers use a hole it fixes, release within 2 days"


class Advisory:
    """One of Mozilla's advisories: its id, when it was announced, its impact and whether attackers use it."""

    def __init__(self, ident: str, announced: datetime.date, impact: str, in_the_wild: bool):
        self.ident, self.announced, self.impact, self.in_the_wild = ident, announced, impact, in_the_wild


def find(pattern: str, text: str, what: str) -> str:
    match = re.search(pattern, text)
    if not match:
        sys.exit(f"Could not read {what}")
    return match.group(1)


def geckoview_of(catalog: str) -> str:
    return find(r'(?m)^geckoview = "([\d.]+)"', catalog, "the GeckoView version")


def ublock_of(build: str) -> str:
    return find(r'ublockVersion = "([\d.]+)"', build, "the uBlock Origin version")


def behind(shipped: str, newest: str) -> bool:
    def key(version: str) -> list[int]:
        return [int(part) for part in version.split(".")]

    return key(shipped) < key(newest)


def built_on(geckoview: str) -> datetime.date | None:
    """The day a GeckoView version such as 162.0.20261218144139 was built, from its build ID."""
    match = re.search(r"\.(\d{8})\d{6}$", geckoview)
    return datetime.datetime.strptime(match.group(1), "%Y%m%d").date() if match else None


def parse_advisory(ident: str, text: str) -> Advisory | None:
    """An advisory for Firefox itself, not only for ESR or Thunderbird, or None."""
    if not re.search(r"(?m)^\s*-\s*Firefox \d", text):
        return None
    announced = datetime.datetime.strptime(find(r"(?m)^announced:\s*(.+?)\s*$", text, ident), "%B %d, %Y").date()
    impact = find(r"(?m)^impact:\s*(\w+)", text, ident)
    return Advisory(ident, announced, impact, re.search(r"in the wild", text, re.IGNORECASE) is not None)


def report(
    release: str | None,
    shipped: dict[str, str],
    main: dict[str, str],
    newest: dict[str, str],
    published_days: int | None,
    advisories: list[Advisory],
) -> tuple[str, str] | None:
    """The issue's title and body, or None when what people install is current.

    [shipped] holds what the latest release ships, or main's when there is no [release]. Each maps
    "GeckoView" and "uBlock Origin" to a version.
    """
    lines = []
    for name in ("GeckoView", "uBlock Origin"):
        if not behind(shipped[name], newest[name]):
            continue
        where = f"The latest release, {release}, ships" if release else "main ships"
        line = f"- {name}: {where} {shipped[name]}, and {newest[name]} is out"
        if name == "GeckoView" and published_days is not None:
            line += f", published {published_days} days ago"
        line += "."
        if release and main[name] != shipped[name]:
            line += f" main ships {main[name]}."
        lines.append(line)
    if not lines:
        return None
    if not release:
        lines.append("- No release is published yet, so this compares main.")
    gecko_behind = behind(shipped["GeckoView"], newest["GeckoView"])
    named = advisories if gecko_behind else []
    if named:
        lines.append("")
        lines.append("Mozilla's advisories announced after the shipped engine was built:")
        for advisory in named:
            wild = ", exploited in the wild" if advisory.in_the_wild else ""
            lines.append(f"- {advisory.ident}: {advisory.impact}{wild}, announced {advisory.announced.isoformat()}.")
    title = TITLE_IN_THE_WILD if any(a.in_the_wild for a in named) else TITLE
    return title, "\n".join(lines) + "\n"


def fetch(url: str, method: str = "GET") -> urllib.request.addinfourl:
    headers = {"User-Agent": "release-check"}
    token = os.environ.get("GH_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        headers["Authorization"] = f"Bearer {token}"
    return urllib.request.urlopen(urllib.request.Request(url, headers=headers, method=method), timeout=30)


def read(url: str) -> str:
    with fetch(url) as response:
        return response.read().decode()


def latest_release() -> str | None:
    """The tag of the latest published release, or None when there is none."""
    done = subprocess.run(["gh", "release", "view", "--json", "tagName", "--jq", ".tagName"], capture_output=True, text=True)
    if done.returncode != 0:
        if "release not found" in done.stderr.lower():
            return None
        sys.exit(f"Could not read the latest release: {done.stderr.strip()}")
    return done.stdout.strip() or None


def file_at(tag: str, path: str) -> str:
    repo = os.environ["GH_REPO"]
    return base64.b64decode(json.loads(read(f"https://api.github.com/repos/{repo}/contents/{path}?ref={tag}"))["content"]).decode()


def published_days(version: str, today: datetime.date) -> int | None:
    try:
        with fetch(f"{MAVEN}/{version}/geckoview-arm64-v8a-{version}.pom", method="HEAD") as response:
            modified = response.headers.get("Last-Modified")
    except urllib.error.URLError:
        return None
    return (today - email.utils.parsedate_to_datetime(modified).date()).days if modified else None


def advisories_since(day: datetime.date, today: datetime.date) -> list[Advisory]:
    """Mozilla's Firefox advisories announced after [day], from the newest 40 of each year since.

    Numbers don't follow the announcement dates, so each is read rather than stopping at the first
    older one. Mozilla announces about 12 a month, so 40 covers a release that is months behind.
    """
    found = []
    for year in range(today.year, day.year - 1, -1):
        names = [entry["name"] for entry in json.loads(read(f"{ADVISORIES}/{year}"))]
        numbered = sorted((int(m.group(1)), n) for n in names if (m := re.fullmatch(r"mfsa\d{4}-(\d+)\.yml", n)))
        for _, name in reversed(numbered[-40:]):
            advisory = parse_advisory(name.removesuffix(".yml"), read(f"https://raw.githubusercontent.com/mozilla/foundation-security-advisories/master/announce/{year}/{name}"))
            if advisory is not None and advisory.announced > day:
                found.append(advisory)
    return sorted(found, key=lambda advisory: advisory.announced, reverse=True)


def main() -> None:
    today = datetime.date.today()
    main_versions = {
        "GeckoView": geckoview_of((ROOT / CATALOG).read_text()),
        "uBlock Origin": ublock_of((ROOT / BUILD).read_text()),
    }
    release = latest_release()
    shipped = main_versions
    if release:
        shipped = {"GeckoView": geckoview_of(file_at(release, CATALOG)), "uBlock Origin": ublock_of(file_at(release, BUILD))}
    newest = {
        "GeckoView": find(r"<release>([\d.]+)</release>", read(f"{MAVEN}/maven-metadata.xml"), "the newest GeckoView"),
        "uBlock Origin": find(r"^([\d.]+)$", json.loads(read(UBLOCK))["tag_name"], "the newest uBlock Origin"),
    }
    gecko_behind = behind(shipped["GeckoView"], newest["GeckoView"])
    built = built_on(shipped["GeckoView"])
    advisories = advisories_since(built, today) if gecko_behind and built else []
    days = published_days(newest["GeckoView"], today) if gecko_behind else None
    issue = report(release, shipped, main_versions, newest, days, advisories)
    if issue:
        print(issue[0])
        print(issue[1], end="")


if __name__ == "__main__":
    main()
