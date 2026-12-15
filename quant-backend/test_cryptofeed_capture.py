import unittest
from types import SimpleNamespace
from cryptofeed_capture import candle_row
class CaptureTest(unittest.TestCase):
    def test_filters(self):
        c=SimpleNamespace(symbol="BTC-USDT",interval="1h",closed=True,stop=1700000000,open=100,high=105,low=95,close=101,volume=10)
        self.assertEqual(candle_row(c,"BTC-USDT","1h",1700000001)[4],101)
        c.closed=False
        self.assertIsNone(candle_row(c,"BTC-USDT","1h",1700000001))
        c.closed=True
        self.assertIsNone(candle_row(c,"ETH-USDT","1h",1700000001))
        self.assertIsNone(candle_row(c,"BTC-USDT","1h",1699999999))
if __name__=="__main__": unittest.main()
