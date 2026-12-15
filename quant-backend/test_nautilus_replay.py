import unittest
from datetime import datetime, timedelta, timezone
from nautilus_replay import validate_interval, score_observations
class ReplayTest(unittest.TestCase):
    def test_interval_and_direction(self):
        start=datetime(2025,1,1,tzinfo=timezone.utc)
        rows=[(start+timedelta(hours=i),100+i,101+i,99+i,100+i,1) for i in range(80)]
        validate_interval(rows,"1h")
        result=score_observations([r[4] for r in rows])
        self.assertEqual(result["observations"],30)
        self.assertEqual(result["direction_accuracy"],1)
        self.assertIsNone(score_observations([100]*80)["direction_accuracy"])
        with self.assertRaises(ValueError): validate_interval(rows,"15m")
        with self.assertRaises(ValueError): validate_interval(rows[:30],"1h")
if __name__=="__main__": unittest.main()
