import unittest
import tempfile
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
from quant_core import indicators, replay, load_bars, evaluate_predictions
from engine_bridge import inventory, read_report

class ResearchTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path=Path(self.temp.name)/"bars.csv"
        start=datetime.now(timezone.utc)-timedelta(days=100)
        lines=["timestamp,open,high,low,close,volume"]
        for i in range(80):
            c=100+i
            lines.append(f"{(start+timedelta(days=i)).isoformat()},{c},{c+1},{c-1},{c},100")
        self.path.write_text("\n".join(lines))
    def test_core(self):
        bars=load_bars(self.path)
        self.assertEqual(indicators(bars)["rsi14_simple"],100)
        self.assertEqual(replay(bars)["evaluation_bars"],30)
        self.assertGreater(replay(bars)["paper_return"],0)
    def test_duplicate(self):
        with self.path.open("a") as f: f.write("\n"+self.path.read_text().splitlines()[-1])
        with self.assertRaises(ValueError): load_bars(self.path)
    def test_inventory(self):
        self.assertEqual(len(inventory()),8)
        self.assertTrue(all(v["status"]=="not_connected" for v in inventory().values()))
    def test_report(self):
        p=Path(self.temp.name)/"r.json"
        p.write_text(json.dumps({"engine":"finrl","market":"NSE","symbol":"ABC","as_of":"2025-01-01T00:00:00Z","version":"test","source":"fixture","summary":"offline"}))
        self.assertEqual(read_report(p,"finrl","NSE","ABC","2025-02-01T00:00:00Z")["status"],"imported_unverified")
        with self.assertRaises(ValueError): read_report(p,"finrl","NSE","ABC","2024-01-01T00:00:00Z")
    def test_outcome(self):
        self.assertEqual(evaluate_predictions([dict(reference=10,prediction=12,actual=11,issued_at="2025-01-01T00:00:00Z",realized_at="2025-01-02T00:00:00Z")])["direction_accuracy"],1)

if __name__=="__main__": unittest.main()
