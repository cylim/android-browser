#!/bin/sh
# Downloads Brave's and Firefox's lists of tracking parameters again, which
# TrackingParametersTest checks TrackingParameters.NAMES against, and notes the day. Run the unit
# tests after it: a name a list added that Okapi lacks fails them, and the test names it.
set -eu
cd "$(dirname "$0")/app/src/test/resources/tracking"
# Brave's global and site lists (brave/adblock-lists).
curl -fsS https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/query-filter.json -o brave-query-filter.json
# The query-stripping collection of Mozilla's Remote Settings, which Firefox strips in strict mode.
curl -fsS 'https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/query-stripping/changeset?_expected=0' -o firefox-query-stripping.json
date -u +%Y-%m-%d > read-on.txt
