"""Synthetic forecast alignment and accuracy tests."""
import unittest
from datetime import datetime, timedelta, timezone
from forecast_evaluation import score_forecasts

class ForecastEvaluationTest(unittest.TestCase):
    def setUp(self):
        start = datetime(2025, 1, 1, tzinfo=timezone.utc)
        self.rows = [(start + timedelta(hours=i), p, p+2, p-2, p, 10)
                     for i, p in enumerate((100, 102, 101, 101))]

    def forecast(self, i, j, price):
        return {"issued_at": self.rows[i][0].isoformat(),
                "target_at": self.rows[j][0].isoformat(), "prediction": price}

    def test_baseline_and_direction(self):
        r = score_forecasts(self.rows, [self.forecast(0,1,102),
                                       self.forecast(1,2,101),
                                       self.forecast(2,3,101)])
        self.assertEqual(r["count"], 3)
        self.assertEqual(r["mae"], 0)
        self.assertEqual(r["persistence_mae"], 1)
        self.assertEqual(r["mae_skill_vs_persistence"], 1)
        self.assertEqual(r["direction_accuracy"], 1)
        self.assertFalse(r["orders_enabled"])
        self.assertEqual(r["status"], "historical_unverified_evaluation")

    def test_zero_baseline(self):
        r = score_forecasts(self.rows, [self.forecast(2,3,103)])
        self.assertIsNone(r["mae_skill_vs_persistence"])
        self.assertEqual(r["mae"], 2)

    def test_reject_bad_alignment_and_duplicates(self):
        for records in ([], [self.forecast(0,2,101)],
                        [self.forecast(1,0,101)],
                        [self.forecast(0,1,102)] * 2,
                        [self.forecast(0,1,float("nan"))],
                        [self.forecast(0,1,-1)]):
            with self.subTest(records=records):
                with self.assertRaises(ValueError):
                    score_forecasts(self.rows, records)

if __name__ == "__main__":
    unittest.main()
