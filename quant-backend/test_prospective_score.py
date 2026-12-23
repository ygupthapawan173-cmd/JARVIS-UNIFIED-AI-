import unittest
from prospective_score import score, STEP

class ProspectiveScoreTest(unittest.TestCase):
    def setUp(self):
        self.last = 1797332399999
        self.target = self.last + STEP
        self.issued = self.last + 1000
        self.archived = self.last + 2000
        self.now = self.target + 1000
        self.record = {"symbol":"BTCUSDT","last_closed_at_ms":self.last,
                       "capture_at_ms":self.last+500,"issued_at_ms":self.issued,
                       "target_close_at_ms":self.target,
                       "forecast":{"next_bar_estimate":103,
                       "quality_gate":{"reference_close":100,"selected_estimate":100,
                       "status":"persistence_no_validated_edge"}}}
        self.candle = [self.last+1,"100","105","99","104","1",self.target]
    def test_valid(self):
        r=score(self.record,self.candle,self.now,self.archived)
        self.assertEqual(r["raw_model_absolute_error"],1)
        self.assertEqual(r["selected_absolute_error"],4)
        self.assertEqual(r["persistence_absolute_error"],4)
    def test_reject_late_archive(self):
        with self.assertRaises(ValueError):
            score(self.record,self.candle,self.now,self.target)
    def test_reject_unclosed(self):
        with self.assertRaises(ValueError):
            score(self.record,self.candle,self.target,self.archived)
    def test_reject_wrong_candle(self):
        self.candle[0] += 1
        with self.assertRaises(ValueError):
            score(self.record,self.candle,self.now,self.archived)
    def test_reject_wrong_gate(self):
        self.record["forecast"]["quality_gate"]["selected_estimate"]=103
        with self.assertRaises(ValueError):
            score(self.record,self.candle,self.now,self.archived)
class CaptureSelectionTest(unittest.TestCase):
    def setUp(self):
        from unittest.mock import patch
        import select_capture as selector
        import json
        self.selector = selector
        self.repo = "owner/repo"
        self.at = 1797947999999
        self.now = self.at + 7*STEP
        self.items = {}
        self.payloads = {}
        def api(path):
            if path.startswith("workflows/"):
                return {"workflow_runs": [{"id": 2}, {"id": 1}]}
            key = int(path.split("/")[1])
            if "artifacts" in path:
                return {"artifacts": [self.items[key]]}
            return dict(id=key, name="Quant public market history validation", head_branch="main",
                        path=".github/workflows/quant-real-market-history.yml", conclusion="success",
                        head_repository={"full_name": self.repo}, event="schedule")
        for key, target, stamp in [(1, self.at, "2026-12-22T13:54:57Z"),
                                   (2, self.at + 6*STEP, "2026-12-22T20:00:22Z")]:
            self.items[key] = dict(id=key, name=selector.ARTIFACT, expired=False, created_at=stamp)
            self.payloads[key] = json.dumps(dict(status="retrospective_public_market_validation",
                interval="1h", reports=[dict(symbol=s, last_closed_at_ms=target-STEP,
                target_close_at_ms=target, capture_at_ms=target-500000,
                issued_at_ms=target-400000) for s in selector.SYMBOLS])).encode()
        for mock in [patch.object(selector, "api", api),
                     patch.object(selector, "read_evaluation", lambda item: self.payloads[item["id"]])]:
            mock.start()
            self.addCleanup(mock.stop)

    def test_delayed_scheduler_skips_late_archive(self):
        self.assertEqual(self.selector.select(self.repo, self.now)[0], 1)

    def test_manual_does_not_substitute(self):
        with self.assertRaises(ValueError):
            self.selector.select(self.repo, self.now, 2)

    def test_unclosed_and_stale_windows(self):
        for now in (self.at, self.now + 48*STEP):
            with self.assertRaises(ValueError):
                self.selector.select(self.repo, now)

    def test_expired_and_wrong_repository(self):
        with self.assertRaises(ValueError):
            self.selector.select("another/repo", self.now)
        self.items[1]["expired"] = True
        with self.assertRaises(ValueError):
            self.selector.select(self.repo, self.now)

    def test_newest_eligible_wins(self):
        self.items[2]["created_at"] = "2026-12-22T19:55:00Z"
        self.assertEqual(self.selector.select(self.repo, self.now)[0], 2)

if __name__=="__main__":
    unittest.main()
