import unittest
import tempfile
from pathlib import Path
from report_service import handler, report_for
from test_quant import ResearchTest

class ReportServiceTest(unittest.TestCase):
    def test_token(self):
        with self.assertRaises(ValueError): handler(".", "short")
    def test_report(self):
        fixture = ResearchTest()
        fixture.setUp()
        try:
            root=Path(fixture.temp.name)
            (root/"NSE").mkdir()
            (root/"NSE"/"ABC.csv").write_text(fixture.path.read_text())
            data=report_for(root,"NSE","ABC")
            self.assertFalse(data["orders_enabled"])
            self.assertEqual(data["status"],"historical_research")
            with self.assertRaises(ValueError): report_for(root,"NSE","../ABC")
            with self.assertRaises(ValueError): report_for(root,"invalid","ABC")
        finally:
            fixture.doCleanups()
if __name__ == "__main__": unittest.main()
