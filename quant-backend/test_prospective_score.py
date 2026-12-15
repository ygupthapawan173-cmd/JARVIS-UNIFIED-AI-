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
if __name__=="__main__":
    unittest.main()
