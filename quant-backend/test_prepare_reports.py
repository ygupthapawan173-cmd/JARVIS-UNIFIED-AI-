import tempfile
import unittest
from pathlib import Path
from prepare_reports import write_report
from engine_bridge import read_report
class PreparedReportTest(unittest.TestCase):
    def test_roundtrip(self):
        with tempfile.TemporaryDirectory() as d:
            path=write_report(d,"CRYPTO","BTCUSDT","chronos",{"as_of":"2025-01-01T00:00:00Z","q50":100},"fixture","fixture","Synthetic fixture, not live data")
            self.assertEqual(path,Path(d)/"reports"/"chronos"/"CRYPTO"/"BTCUSDT.json")
            data=read_report(path,"chronos","CRYPTO","BTCUSDT","2025-02-01T00:00:00Z")
            self.assertEqual(data["status"],"imported_unverified")
            with self.assertRaises(ValueError): write_report(d,"CRYPTO","../BTC","chronos",{},"x","x","x")
            with self.assertRaises(ValueError): write_report(d,"CRYPTO","BTCUSDT","unknown",{},"x","x","x")
if __name__=="__main__": unittest.main()
