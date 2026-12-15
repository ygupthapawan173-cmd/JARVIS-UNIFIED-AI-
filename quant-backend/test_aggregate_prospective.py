import unittest
from aggregate_prospective import aggregate, SYMBOLS

def fixture(target=3600000):
    return {"status":"prospective_single_window_observations","orders_enabled":False,
            "sample_count":3,"reports":[{"symbol":s,"issued_at_ms":target-1000,
            "target_close_at_ms":target,"gate_status":"persistence_no_validated_edge",
            "raw_model_absolute_error":3.0,"selected_absolute_error":2.0,
            "persistence_absolute_error":2.0} for s in SYMBOLS]}

class AggregateTest(unittest.TestCase):
    def test_dedup_and_summary(self):
        a=fixture()
        r=aggregate([a,a,fixture(7200000)])
        self.assertEqual(r["unique_samples"],6)
        self.assertEqual(r["reports"][0]["independent_target_windows"],2)
        self.assertEqual(r["reports"][0]["selected_relative_skill"],0)
        self.assertFalse(r["generalized_accuracy_verified"])
    def test_reject_conflict(self):
        a,b=fixture(),fixture()
        b["reports"][0]["selected_absolute_error"]=1.0
        with self.assertRaises(ValueError): aggregate([a,b])
    def test_reject_nonfinite(self):
        a=fixture()
        a["reports"][0]["raw_model_absolute_error"]=float("nan")
        with self.assertRaises(ValueError): aggregate([a])
if __name__=="__main__":
    unittest.main()
