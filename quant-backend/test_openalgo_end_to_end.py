"""End-to-end OpenAlgo authorized export CLI tests; no broker or network access."""
import json
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from report_service import report_for, quote_for

SCRIPT = Path(__file__).resolve().with_name("openalgo_import.py")

class OpenAlgoIntegrationTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.start = datetime(2025, 1, 1, tzinfo=timezone.utc)

    def run_import(self, market, mode, value, export):
        path = self.root / "export.json"
        path.write_text(json.dumps(export), encoding="utf-8")
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--data", str(self.root),
             "--market", market, "--symbol", "FIXTURE", "--export",
             str(path), mode, value], capture_output=True, text=True, timeout=15)

    def test_history_and_backend_report(self):
        data = [{"timestamp": int((self.start+timedelta(minutes=5*i)).timestamp()),
                 "open": 100+i, "high": 102+i, "low": 98+i,
                 "close": 101+i, "volume": 1000} for i in range(80)]
        export = {"status": "success", "data": data}
        for market in ("NSE", "BSE"):
            with self.subTest(market=market):
                r = self.run_import(market, "--history-open-minutes", "5", export)
                self.assertEqual(r.returncode, 0, r.stderr)
                report = report_for(self.root, market, "FIXTURE")
                self.assertEqual(report["metrics"]["last_close"], 180)
                self.assertEqual(report["metrics"]["as_of"],
                                 (self.start+timedelta(minutes=400)).isoformat())
                self.assertTrue(any(e["engine"] == "openalgo" and
                                    e["status"] == "imported_unverified"
                                    for e in report["evidence"]))
                self.assertFalse(report["orders_enabled"])
                path = self.root / market / "FIXTURE.csv"
                original = path.read_bytes()
                data[-1]["close"] = 179
                duplicate = self.run_import(market, "--history-open-minutes", "5", export)
                self.assertNotEqual(duplicate.returncode, 0)
                self.assertEqual(path.read_bytes(), original)
                data[-1]["close"] = 180

    def test_quote_snapshot_remains_delayed(self):
        r = self.run_import("NSE", "--quote-observed-at", self.start.isoformat(),
                            {"status": "success", "data": {"ltp": 125.5}})
        self.assertEqual(r.returncode, 0, r.stderr)
        q = quote_for(self.root, "NSE", "FIXTURE")
        self.assertEqual(q["price"], 125.5)
        self.assertTrue(q["delayed"])
        self.assertFalse(q["orders_enabled"])
        self.assertIn("OpenAlgo", q["source"])

    def test_failed_export_creates_no_market_data(self):
        r = self.run_import("BSE", "--history-open-minutes", "5",
                            {"status": "error", "data": []})
        self.assertNotEqual(r.returncode, 0)
        self.assertFalse((self.root/"BSE"/"FIXTURE.csv").exists())

if __name__ == "__main__":
    unittest.main()
