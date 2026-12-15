import unittest
import tempfile
from pathlib import Path
from http.server import HTTPServer
from threading import Thread
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from report_service import handler, report_for, quote_for
import json
from test_quant import ResearchTest

class ReportServiceTest(unittest.TestCase):
    def test_http_roundtrip(self):
        token="test-only-private-token-123456"
        with tempfile.TemporaryDirectory() as d:
            server=HTTPServer(("127.0.0.1",0),handler(d,token))
            thread=Thread(target=server.serve_forever,daemon=True)
            thread.start()
            try:
                url=f"http://127.0.0.1:{server.server_port}/v1/health"
                with self.assertRaises(HTTPError) as denied: urlopen(url,timeout=3)
                self.assertEqual(denied.exception.code,401)
                with urlopen(Request(url,headers={"Authorization":"Bearer "+token}),timeout=3) as response:
                    result=json.load(response)
                self.assertEqual(result["schema"],1)
                self.assertFalse(result["orders_enabled"])
                self.assertEqual(len(result["engines"]),8)
            finally:
                server.shutdown()
                server.server_close()
                thread.join(timeout=3)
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
    def test_quote(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            (root/"quotes"/"NSE").mkdir(parents=True)
            path=root/"quotes"/"NSE"/"ABC.json"
            data={"market":"NSE","symbol":"ABC","currency":"INR","price":100,"as_of":"2025-01-01T00:00:00Z","source":"authorized fixture","delayed":True}
            path.write_text(json.dumps(data))
            quote=quote_for(root,"NSE","ABC")
            self.assertTrue(quote["delayed"])
            self.assertEqual(quote["price"],100)
            data["symbol"]="OTHER"
            path.write_text(json.dumps(data))
            with self.assertRaises(ValueError): quote_for(root,"NSE","ABC")
if __name__ == "__main__": unittest.main()
