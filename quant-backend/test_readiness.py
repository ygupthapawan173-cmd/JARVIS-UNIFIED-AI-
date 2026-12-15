"""Readiness diagnostics tests use only synthetic data and mock package discovery."""
import csv
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest.mock import patch

from quant_core import ENGINES
from readiness import inspect_readiness

class ReadinessTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        mock = patch("readiness.inventory", return_value={
            name: {"package_present": name == "chronos", "status": "not_connected"}
            for name in ENGINES})
        mock.start()
        self.addCleanup(mock.stop)

    def test_empty_directory(self):
        r = inspect_readiness(self.root, "NSE", "FIXTURE")
        self.assertEqual(r["history"]["status"], "missing_or_invalid")
        self.assertEqual(r["package_present_count"], 1)
        self.assertEqual(r["connected_count"], 0)
        self.assertEqual(r["imported_report_count"], 0)
        self.assertFalse(r["service_token_configured"])
        self.assertFalse(r["orders_enabled"])

    def test_report_and_package_never_count_as_runtime(self):
        folder = self.root / "NSE"
        folder.mkdir()
        start = datetime(2025, 1, 1, tzinfo=timezone.utc)
        with (folder / "FIXTURE.csv").open("w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["timestamp", "open", "high", "low", "close", "volume"])
            for i in range(60):
                w.writerow([(start + timedelta(hours=i)).isoformat(), 100, 102, 98, 101, 10])
        path = self.root / "reports" / "chronos" / "NSE" / "FIXTURE.json"
        path.parent.mkdir(parents=True)
        path.write_text(json.dumps({"engine": "chronos", "market": "NSE",
            "symbol": "FIXTURE", "as_of": start.isoformat(), "version": "fixture",
            "source": "synthetic", "summary": "test only"}), encoding="utf-8")
        r = inspect_readiness(self.root, "NSE", "FIXTURE", True)
        self.assertEqual(r["history"]["bars"], 60)
        self.assertEqual(r["imported_report_count"], 1)
        self.assertEqual(r["runtime_verified_count"], 0)
        self.assertTrue(r["service_token_configured"])
        self.assertFalse(r["remote_service_verified"])
        path.write_text("[]", encoding="utf-8")
        self.assertEqual(inspect_readiness(self.root, "NSE", "FIXTURE")["imported_report_count"], 0)

    def test_invalid_symbol(self):
        with self.assertRaises(ValueError):
            inspect_readiness(self.root, "NSE", "../other")

if __name__ == "__main__":
    unittest.main()
