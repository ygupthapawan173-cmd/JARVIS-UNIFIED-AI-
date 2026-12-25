import unittest
from datetime import datetime, timedelta, timezone

from regime_backtest import classify_regime, headline_sentiment, walk_forward_backtest


class RegimeBacktestTest(unittest.TestCase):
    def _bars(self, count=100, step=0.6):
        start = datetime(2026, 1, 1, tzinfo=timezone.utc)
        rows = []
        px = 100.0
        for i in range(count):
            op = px
            cl = px + step
            hi = max(op, cl) + 0.5
            lo = min(op, cl) - 0.5
            rows.append((start + timedelta(hours=i), op, hi, lo, cl, 1000.0))
            px = cl
        return rows

    def test_classify_regime_up_down_sideways(self):
        self.assertEqual(classify_regime([100 + i * 0.8 for i in range(40)])["regime"], "TRENDING_UP")
        self.assertEqual(classify_regime([150 - i * 0.8 for i in range(40)])["regime"], "TRENDING_DOWN")
        self.assertEqual(classify_regime([100.0 for _ in range(40)])["regime"], "SIDEWAYS")

    def test_walk_forward_backtest(self):
        res = walk_forward_backtest(self._bars(100, 0.7), train_window=40, test_window=20, fee_bps=10)
        self.assertFalse(res["orders_enabled"])
        self.assertEqual(res["folds"], 3)
        self.assertGreater(res["compound_return"], 0.0)

    def test_headline_sentiment(self):
        self.assertEqual(headline_sentiment(["Strong quarterly profit growth and record rally"])["label"], "POSITIVE")
        self.assertEqual(headline_sentiment(["Debt probe and major quarterly loss crash"])["label"], "NEGATIVE")


if __name__ == "__main__":
    unittest.main()
