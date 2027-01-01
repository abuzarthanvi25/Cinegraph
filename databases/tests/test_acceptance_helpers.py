"""Offline regression tests for the safety gates and test-report enforcement."""

import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

import fixture_support as fixture

GATE = Path(__file__).with_name("check_test_reports.py")


class SafetyTests(unittest.TestCase):
    def test_explicit_fixture_opt_in(self):
        with (
            patch.dict(os.environ, {"CINEGRAPH_DISPOSABLE_FIXTURE": "0"}),
            patch.object(fixture, "MongoClient") as mongo,
        ):
            with self.assertRaisesRegex(AssertionError, "CINEGRAPH_DISPOSABLE_FIXTURE"):
                fixture.open_fixture()
            mongo.assert_not_called()

    def test_nonlocal_api_rejected(self):
        with (
            patch.dict(os.environ, {"CINEGRAPH_DISPOSABLE_FIXTURE": "1"}),
            patch.object(fixture, "BASE", "https://example.com"),
            self.assertRaisesRegex(AssertionError, "Local API"),
        ):
            fixture.open_fixture()

    def test_unknown_database_rejected_and_clients_closed(self):
        with (
            patch.dict(
                os.environ,
                {
                    "CINEGRAPH_DISPOSABLE_FIXTURE": "1",
                    "MONGO_URI": "unused",
                    "NEO4J_URI": "unused",
                    "NEO4J_PASSWORD": "unused",
                },
            ),
            patch.object(fixture, "MongoClient") as mongo,
            patch.object(fixture, "GraphDatabase") as neo,
        ):
            db = mongo.return_value.get_default_database.return_value.with_options.return_value
            db.name = "cinegraph_stage_full"
            with self.assertRaisesRegex(AssertionError, "not real data"):
                fixture.open_fixture()
            mongo.return_value.close.assert_called_once()
            neo.driver.return_value.close.assert_called_once()

    def test_timeout_does_not_pass(self):
        with self.assertRaisesRegex(AssertionError, "outbox"):
            fixture.eventually(lambda: False, timeout=0, label="outbox")

    def test_cursor_mismatch_detected(self):
        db, graph = Mock(), Mock()
        db.pending_sync.count_documents.return_value = 0
        db.pending_sync.find_one.return_value = {"value": 4}
        graph.execute_query.return_value.records = [{"n": 3}]
        with self.assertRaisesRegex(AssertionError, "cursor differ"):
            fixture.wait_clean(db, graph)

    def test_duplicate_rating_edges_detected(self):
        db, graph = Mock(), Mock()
        rating = {"userId": "u", "movieId": 1, "rating": 4.5}
        db.ratings.find.return_value = [rating]
        graph.execute_query.return_value.records = [rating, rating]
        with self.assertRaisesRegex(AssertionError, "multiplicities"):
            fixture.assert_consistent(db, graph)


class ReportGateTests(unittest.TestCase):
    # Maven 3.6 reports nested JUnit classes inside their parent's report.
    LIVE_CLASS = "it.unipi.lsmdb.cinegraph.service.AdminWorkflowIntegrationTests$LiveMongoToNeo4jSync"
    LIVE_METHOD = "replaysUserPersonMovieRatingAndMovieDeleteToLiveNeo4jAndCleansUp"
    REQUIRED = [
        ("AnalyticsPipelineTests", "AnalyticsPipelineTests", "aggregatesFixture", False),
        ("MutationCascadeIntegrationTests", "MutationCascadeIntegrationTests", "cascade", False),
        ("AdminWorkflowIntegrationTests", LIVE_CLASS, LIVE_METHOD, False),
    ]

    def run_gate(self, reports):
        from xml.etree.ElementTree import Element, SubElement, ElementTree

        with tempfile.TemporaryDirectory() as temp:
            for index, (suite_name, classname, method, skipped) in enumerate(reports):
                suite = Element("testsuite", name=suite_name, tests="1",
                                failures="0", errors="0", skipped=str(int(skipped)))
                case = SubElement(suite, "testcase", classname=classname, name=method)
                if skipped:
                    SubElement(case, "skipped")
                ElementTree(suite).write(Path(temp) / f"TEST-{index}.xml", encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(GATE), temp], capture_output=True, check=False
            )

    def test_missing_reports_fail(self):
        self.assertNotEqual(self.run_gate([]).returncode, 0)

    def test_skipped_or_missing_live_test_fails(self):
        self.assertNotEqual(self.run_gate(self.REQUIRED[:2]).returncode, 0)
        skipped = ("AdminWorkflowIntegrationTests", self.LIVE_CLASS, self.LIVE_METHOD, True)
        self.assertNotEqual(self.run_gate(self.REQUIRED[:2] + [skipped]).returncode, 0)

    def test_all_live_reports_pass(self):
        result = self.run_gate(self.REQUIRED)
        self.assertEqual(result.returncode, 0, result.stderr.decode())

    def test_parent_suite_without_live_case_fails(self):
        unrelated = ("AdminWorkflowIntegrationTests", "AdminWorkflowIntegrationTests", "other", False)
        self.assertNotEqual(self.run_gate(self.REQUIRED[:2] + [unrelated]).returncode, 0)


if __name__ == "__main__":
    unittest.main()
