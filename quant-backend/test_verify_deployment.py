import unittest
from quant_core import ENGINES
from verify_deployment import verify, validate_origin

TOKEN = "synthetic-test-token-not-a-secret"

class DeploymentVerificationTest(unittest.TestCase):
    def test_origin(self):
        self.assertEqual(validate_origin("https://quant.example/"),"https://quant.example")
        for origin in ("http://quant.example","https://user@quant.example",
                       "https://quant.example/path","https://quant.example?x=1",
                       "https://quant.example#x"):
            with self.subTest(origin=origin), self.assertRaises(ValueError):
                validate_origin(origin)

    def test_report_and_delayed_quote(self):
        def fetch(path, auth):
            if not auth:
                return 401, {}
            if path == "/v1/health":
                return 200, {"schema":1,"status":"historical_only",
                             "orders_enabled":False,"engines":dict.fromkeys(ENGINES)}
            if path.startswith("/v1/analyze?"):
                return 200, {"schema":1,"market":"NSE","symbol":"FIXTURE",
                             "status":"historical_research","orders_enabled":False,
                             "metrics":{"last_close":100,"as_of":"2025-01-01T00:00:00+00:00"}}
            return 200, {"schema":1,"market":"NSE","symbol":"FIXTURE",
                         "status":"snapshot","currency":"INR","price":100,
                         "orders_enabled":False,"delayed":True}
        result = verify("https://quant.example",TOKEN,"NSE","FIXTURE",fetch)
        self.assertTrue(result["history_verified"])
        self.assertEqual(result["quote_status"],"delayed_snapshot")
        self.assertFalse(result["live_feed_verified"])
        self.assertFalse(result["orders_enabled"])

    def test_missing_data_not_ready(self):
        def fetch(path, auth):
            if not auth:
                return 401, {}
            if path == "/v1/health":
                return 200, {"schema":1,"status":"historical_only",
                             "orders_enabled":False,"engines":dict.fromkeys(ENGINES)}
            return 422, {}
        result = verify("https://quant.example",TOKEN,"NSE","FIXTURE",fetch)
        self.assertTrue(result["health_verified"])
        self.assertFalse(result["history_verified"])
        self.assertEqual(result["quote_status"],"missing_or_invalid")

    def test_auth_and_redirect_failure(self):
        for status in (200,301,302,403):
            with self.subTest(status=status), self.assertRaises(ValueError):
                verify("https://quant.example",TOKEN,"NSE","FIXTURE",
                       lambda path, auth: (status,{}))

if __name__ == "__main__":
    unittest.main()
