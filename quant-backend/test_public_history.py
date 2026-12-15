import unittest
from public_history import parse_candles
class PublicHistoryTest(unittest.TestCase):
    def fixture(self):
        base=1700000000000
        return [[base+i*3600000,"100","105","95","101","10",base+(i+1)*3600000-1] for i in range(65)]
    def test_closed_only(self):
        rows=self.fixture()
        result=parse_candles(rows,"1h",rows[-1][6])
        self.assertEqual(len(result),64)
        self.assertEqual(result[0][4],101)
    def test_gap(self):
        rows=self.fixture()
        rows.pop(30)
        with self.assertRaises(ValueError): parse_candles(rows,"1h",rows[-1][6]+1)
    def test_bad_price(self):
        rows=self.fixture()
        rows[0][2]="90"
        with self.assertRaises(ValueError): parse_candles(rows,"1h",rows[-1][6]+1)
if __name__=="__main__": unittest.main()
