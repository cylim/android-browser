#!/bin/sh
# Fails when the docs that describe today's Okapi name its old engine or its old downloader:
# Okapi renders with GeckoView (ADR 0006) and writes downloads itself through MediaStore.
# The ADRs, the changelog and the roadmap keep that history on purpose, so they aren't checked.
# Google's policy term "webview", in lower case, is allowed.
set -eu
cd "$(dirname "$0")/../.."
found=$(grep -rnE 'WebView|DownloadManager|DownloadRedirects|MetricsOptOut|[Dd]ownload service' README.md docs/SPEC.md docs/playstore website/public || true)
if [ -n "$found" ]; then
  echo "These lines describe an engine or downloader Okapi no longer uses:"
  echo "$found"
  exit 1
fi
