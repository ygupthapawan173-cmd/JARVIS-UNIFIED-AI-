"""Aggregate independent, archived forecast score artifacts without duplicating target windows."""
import argparse
import json
import math
import pathlib
from collections import defaultdict

SYMBOLS = ("BTCUSDT", "ETHUSDT", "SOLUSDT")
FIELDS = ("raw_model_absolute_error", "selected_absolute_error", "persistence_absolute_error")

def aggregate(documents):
    seen = {}
    for doc in documents:
        if doc["status"] != "prospective_single_window_observations" or doc["orders_enabled"] is not False:
            raise ValueError("invalid score document")
        reports = doc["reports"]
        if sorted(r["symbol"] for r in reports) != sorted(SYMBOLS) or doc["sample_count"] != len(reports):
            raise ValueError("unexpected report set")
        for r in reports:
            key = (r["symbol"], int(r["target_close_at_ms"]))
            if not 0 < int(r["issued_at_ms"]) < key[1]:
                raise ValueError("invalid chronology")
            if r["gate_status"] not in ("persistence_no_validated_edge", "model_research_only"):
                raise ValueError("invalid gate status")
            if not all(math.isfinite(float(r[k])) and float(r[k]) >= 0 for k in FIELDS):
                raise ValueError("invalid errors")
            if key in seen and seen[key] != r:
                raise ValueError("conflicting duplicate target")
            seen[key] = r
    grouped = defaultdict(list)
    for (symbol, _), r in seen.items():
        grouped[symbol].append(r)
    out = []
    for symbol in SYMBOLS:
        rows = grouped[symbol]
        n = len(rows)
        means = {k: sum(float(r[k]) for r in rows)/n for k in FIELDS} if n else {}
        base = means.get("persistence_absolute_error", 0)
        out.append({"symbol": symbol, "independent_target_windows": n,
                    "first_target_ms": min((r["target_close_at_ms"] for r in rows), default=None),
                    "last_target_ms": max((r["target_close_at_ms"] for r in rows), default=None),
                    "mean_absolute_errors": means,
                    "selected_relative_skill": 1-means["selected_absolute_error"]/base if base>0 else None,
                    "model_selected_windows": sum(r["gate_status"]=="model_research_only" for r in rows)})
    return {"status":"prospective_observation_summary", "unique_samples":len(seen),
            "generalized_accuracy_verified":False, "orders_enabled":False, "reports":out}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("inputs", nargs="+", type=pathlib.Path)
    p.add_argument("--output", type=pathlib.Path, required=True)
    a=p.parse_args()
    result=aggregate([json.loads(path.read_text()) for path in a.inputs])
    a.output.write_text(json.dumps(result,indent=2))
    print(json.dumps(result,indent=2))

if __name__=="__main__":
    main()
