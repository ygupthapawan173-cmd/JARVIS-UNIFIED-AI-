"""Synthetic integration checks; not native engine, market feed or device tests."""
import csv
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from quant_core import ENGINES
from report_service import report_for, quote_for


class AllEngineReportIntegrationTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        start = datetime(2025, 1, 1, tzinfo=timezone.utc)
        self.cutoff = (start + timedelta(hours=79)).isoformat()
        folder = self.root / "NSE"
        folder.mkdir()
        with (folder / "FIXTURE.csv").open("w", newline="", encoding="utf-8") as f:
            w = csv.writer(f)
            w.writerow(["timestamp", "open", "high", "low", "close", "volume"])
            for i in range(80):
                p = 100 + i / 10
                w.writerow([(start + timedelta(hours=i)).isoformat(),
                            p, p+2, p-2, p+1, 1000])

    def evidence(self, engine, **changes):
        path = self.root / "reports" / engine / "NSE" / "FIXTURE.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        row = {"engine": engine, "market": "NSE", "symbol": "FIXTURE",
               "as_of": self.cutoff, "version": "synthetic-fixture",
               "source": "CI fixture, not market data",
               "summary": "Synthetic integration test"}
        row.update(changes)
        path.write_text(json.dumps(row), encoding="utf-8")

    def test_all_eight_reports_preserve_unverified_status(self):
        for engine in ENGINES:
            self.evidence(engine)
        result = report_for(self.root, "NSE", "FIXTURE")
        self.assertEqual(set(result["engines"]), set(ENGINES))
        self.assertEqual({r["engine"] for r in result["evidence"]}, set(ENGINES))
        self.assertEqual(len(result["evidence"]), 8)
        self.assertTrue(all(r["status"] == "imported_unverified" for r in result["evidence"]))
        self.assertTrue(all(r["status"] == "not_connected" for r in result["engines"].values()))
        self.assertFalse(result["orders_enabled"])

    def test_partial_evidence_is_not_promoted(self):
        self.evidence("qlib")
        self.evidence("chronos", as_of="2099-01-01T00:00:00Z")
        self.evidence("finrl", symbol="OTHER")
        self.evidence("rd-agent", source="")
        result = report_for(self.root, "NSE", "FIXTURE")
        self.assertEqual([r["engine"] for r in result["evidence"]], ["qlib"])
        self.assertFalse(result["orders_enabled"])

    def test_corrupt_optional_reports_do_not_break_analysis(self):
        self.evidence("qlib")
        self.evidence("chronos", as_of=123)
        self.evidence("finrl")
        path = self.root / "reports" / "finrl" / "NSE" / "FIXTURE.json"
        path.write_text("[]", encoding="utf-8")
        result = report_for(self.root, "NSE", "FIXTURE")
        self.assertEqual([r["engine"] for r in result["evidence"]], ["qlib"])

    def test_malformed_quote_types_are_rejected(self):
        path = self.root / "quotes" / "NSE" / "FIXTURE.json"
        path.parent.mkdir(parents=True)
        base = {"market": "NSE", "symbol": "FIXTURE", "currency": "INR",
                "price": 100, "as_of": self.cutoff, "source": "synthetic fixture",
                "delayed": True}
        for invalid in ([], None, dict(base, price=True), dict(base, price="100"),
                        dict(base, as_of=123)):
            with self.subTest(invalid=invalid):
                path.write_text(json.dumps(invalid), encoding="utf-8")
                with self.assertRaises(ValueError):
                    quote_for(self.root, "NSE", "FIXTURE")

    def test_delayed_quote_preserves_provenance(self):
        path = self.root / "quotes" / "NSE" / "FIXTURE.json"
        path.parent.mkdir(parents=True)
        row = {"market": "NSE", "symbol": "FIXTURE", "currency": "INR",
               "price": 100, "as_of": self.cutoff, "source": "synthetic fixture",
               "delayed": True}
        path.write_text(json.dumps(row), encoding="utf-8")
        result = quote_for(self.root, "NSE", "FIXTURE")
        self.assertTrue(result["delayed"])
        self.assertFalse(result["orders_enabled"])
        self.assertEqual(result["source"], "synthetic fixture")
        row["delayed"] = "false"
        path.write_text(json.dumps(row), encoding="utf-8")
        with self.assertRaises(ValueError):
            quote_for(self.root, "NSE", "FIXTURE")


if __name__ == "__main__":
    unittest.main()
