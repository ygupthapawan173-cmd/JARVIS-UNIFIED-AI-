import unittest
from datetime import datetime, timedelta, timezone
from openalgo_import import history_rows, quote_record, stamp
class OpenAlgoFixtureTest(unittest.TestCase):
    def test_history(self):
        start=datetime(2025,1,1,tzinfo=timezone.utc)
        rows=[{"timestamp":(start+timedelta(minutes=5*i)).isoformat(),"open":100,"high":105,"low":99,"close":101,"volume":10} for i in range(65)]
        result=history_rows(rows,5,start+timedelta(minutes=320))
        self.assertEqual(len(result),64)
        self.assertEqual(result[0][0],start+timedelta(minutes=5))
        rows[1]["timestamp"]=rows[0]["timestamp"]
        with self.assertRaises(ValueError): history_rows(rows,5,start+timedelta(days=1))
    def test_quote(self):
        now=datetime(2025,1,2,tzinfo=timezone.utc)
        q=quote_record({"ltp":100},"NSE","ABC","2025-01-01T00:00:00Z",now)
        self.assertTrue(q["delayed"])
        self.assertEqual(q["price"],100)
        with self.assertRaises(ValueError): quote_record({"ltp":100},"NSE","ABC","2025-01-03T00:00:00Z",now)
        with self.assertRaises(ValueError): stamp(1735689600000)
if __name__=="__main__": unittest.main()
