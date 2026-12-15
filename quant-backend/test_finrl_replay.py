import unittest
from finrl_replay import policy,metrics
class FinRLFixtureTest(unittest.TestCase):
    def test_policy_no_future(self):
        prices=list(range(100,180))
        self.assertEqual(policy(prices,49,0),0)
        self.assertEqual(policy(prices,50,0),1)
        self.assertEqual(policy(prices,50,1),0)
        changed=prices[:50]+[1]*30
        self.assertEqual(policy(changed,50,0),1)
        self.assertEqual(policy(list(range(180,100,-1)),50,1),-1)
    def test_metrics(self):
        result=metrics([100,120,90,110])
        self.assertAlmostEqual(result["paper_return"],0.1)
        self.assertAlmostEqual(result["max_drawdown"],0.25)
        with self.assertRaises(ValueError): metrics([100,float("nan")])
        with self.assertRaises(ValueError): metrics([100,0])
if __name__=="__main__": unittest.main()
