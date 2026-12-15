import json
import tempfile
import unittest
from pathlib import Path
from tradingagents_review import parse_events, question_for
class TradingAgentsTest(unittest.TestCase):
    def test_completed_report(self):
        q=question_for("NSE","ABC","2025-01-02")
        events=[
            {"type":"session.started","version":"fixture","model":"fixture"},
            {"type":"turn.started","question":q,"mode":"auto"},
            {"type":"turn.completed","answer":"Historical observation [e1]","sources":[{"id":"e1","tool":"history","source":"fixture","asOf":"2025-01-01"}]}]
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/"events.jsonl"
            def save():
                path.write_text("\n".join(json.dumps({"v":1,"seq":i,"session":"s","turn":"t","event":e}) for i,e in enumerate(events)))
            save()
            result=parse_events(path,q,"2025-01-02")
            self.assertEqual(result["status"],"cli_research_unverified")
            self.assertEqual(len(result["sources"]),1)
            events[-1]["sources"][0]["asOf"]="2025-01-03"
            save()
            with self.assertRaises(ValueError): parse_events(path,q,"2025-01-02")
            events[-1]["sources"][0]["asOf"]="2025-01-01"
            save()
            with self.assertRaises(ValueError): parse_events(path,"wrong request","2025-01-02")
if __name__=="__main__": unittest.main()
