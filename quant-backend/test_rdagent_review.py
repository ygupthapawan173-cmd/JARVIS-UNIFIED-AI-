import csv
import json
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from rdagent_review import audit, definition

class ReviewTest(unittest.TestCase):
    def test_alignment(self):
        start=datetime(2025,1,1,tzinfo=timezone.utc)
        rows=[(start+timedelta(days=i),100+i,101+i,99+i,100+i,1) for i in range(70)]
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/"factor.csv"
            def save(future=False):
                with path.open("w",newline="") as f:
                    w=csv.writer(f);w.writerow(["timestamp","available_at","value"])
                    for i in range(40):
                        at=rows[i][0]
                        w.writerow([at.isoformat(),(at+timedelta(seconds=1) if future and i==0 else at).isoformat(),i])
            save()
            result=audit(rows,path)
            self.assertEqual(result["observations"],40)
            self.assertLess(result["next_close_pearson"],0)
            save(True)
            with self.assertRaises(ValueError): audit(rows,path)
    def test_definition(self):
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/"definition.json"
            path.write_text(json.dumps({"name":"fixture","description":"reviewed","formulation":"x","variables":{"x":"value"}}))
            self.assertEqual(definition(path)["name"],"fixture")
            path.write_text(json.dumps({"name":"fixture","description":"reviewed","formulation":"x","variables":[]}))
            with self.assertRaises(ValueError): definition(path)
if __name__=="__main__": unittest.main()
