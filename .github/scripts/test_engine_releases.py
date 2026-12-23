#!/usr/bin/env python3
"""Tests for engine-releases.py's report, with no network. Run: python3 -I .github/scripts/test_engine_releases.py"""
import datetime
import importlib.util
import pathlib
import unittest

spec = importlib.util.spec_from_file_location("engine_releases", pathlib.Path(__file__).with_name("engine-releases.py"))
er = importlib.util.module_from_spec(spec)
spec.loader.exec_module(er)

OLD = {"GeckoView": "162.0.20261204100000", "uBlock Origin": "1.78.0"}
NEW = {"GeckoView": "162.0.20261218144139", "uBlock Origin": "1.78.0"}

ROUTINE = """announced: December 15, 2026
impact: high
fixed_in:
- Firefox 162.0.1
title: Security Vulnerabilities fixed in Firefox 162.0.1
"""
WILD = """announced: December 20, 2026
impact: critical
fixed_in:
- Firefox 162.0.3
- Firefox ESR 140.6.1
description: Mozilla is aware of reports that this was Exploited In The Wild.
"""
ESR_ONLY = """announced: December 21, 2026
impact: high
fixed_in:
- Firefox ESR 140.6.2
"""


class ReportTest(unittest.TestCase):
    def test_a_release_behind_main_opens_the_issue_and_names_both(self):
        title, body = er.report("v0.1.0", OLD, NEW, NEW, 3, [])
        self.assertEqual(er.TITLE, title)
        self.assertIn("- GeckoView: The latest release, v0.1.0, ships 162.0.20261204100000, and 162.0.20261218144139 is out, published 3 days ago. main ships 162.0.20261218144139.", body)

    def test_a_current_release_closes_it(self):
        self.assertIsNone(er.report("v0.1.0", NEW, NEW, NEW, None, []))

    def test_without_a_release_main_is_compared_and_that_is_said(self):
        self.assertIsNone(er.report(None, NEW, NEW, NEW, None, []))
        _, body = er.report(None, OLD, OLD, NEW, 3, [])
        self.assertIn("- GeckoView: main ships 162.0.20261204100000", body)
        self.assertIn("No release is published yet", body)

    def test_the_issue_names_the_advisories_and_their_impact(self):
        routine = er.parse_advisory("mfsa2026-142", ROUTINE)
        title, body = er.report("v0.1.0", OLD, NEW, NEW, 3, [routine])
        self.assertEqual(er.TITLE, title)
        self.assertIn("- mfsa2026-142: high, announced 2026-12-15.", body)

    def test_only_an_advisory_exploited_in_the_wild_asks_for_the_two_day_release(self):
        wild = er.parse_advisory("mfsa2026-150", WILD)
        self.assertTrue(wild.in_the_wild)
        title, body = er.report("v0.1.0", OLD, NEW, NEW, 3, [wild])
        self.assertEqual(er.TITLE_IN_THE_WILD, title)
        self.assertIn("mfsa2026-150: critical, exploited in the wild", body)

    def test_an_advisory_for_esr_only_is_left_out(self):
        self.assertIsNone(er.parse_advisory("mfsa2026-151", ESR_ONLY))

    def test_a_build_id_names_its_day(self):
        self.assertEqual(datetime.date(2026, 12, 18), er.built_on("162.0.20261218144139"))
        self.assertIsNone(er.built_on("162.0"))


if __name__ == "__main__":
    unittest.main()
