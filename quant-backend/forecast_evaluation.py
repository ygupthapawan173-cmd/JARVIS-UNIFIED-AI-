"""Offline next-closed-bar forecast evaluation; no live signals or orders.

Forecast issuance times are operator assertions, not proof of point-in-time generation.
"""
import argparse
import csv
import json
import math
import statistics
from pathlib import Path

from quant_core import load_bars, utc

def score_forecasts(rows, forecasts):
    """Compare reviewed next-bar forecasts against persistence on identical targets."""
    indices = {row[0]: i for i, row in enumerate(rows)}
    seen = set()
    errors, baseline_errors, directions = [], [], []
    for record in forecasts:
        issued, target = utc(record["issued_at"]), utc(record["target_at"])
        if issued not in indices or target not in indices:
            raise ValueError("forecast timestamps must match closed bars")
        i = indices[issued]
        if indices[target] != i + 1 or issued in seen:
            raise ValueError("expected unique next-bar target")
        prediction = float(record["prediction"])
        if not math.isfinite(prediction) or prediction <= 0:
            raise ValueError("invalid prediction")
        seen.add(issued)
        reference, actual = rows[i][4], rows[i+1][4]
        errors.append(abs(prediction - actual))
        baseline_errors.append(abs(reference - actual))
        directions.append(((prediction > reference) - (prediction < reference)) ==
                          ((actual > reference) - (actual < reference)))
    if not errors:
        raise ValueError("no aligned predictions")
    mae, baseline = statistics.mean(errors), statistics.mean(baseline_errors)
    return {"schema": 1, "status": "historical_unverified_evaluation",
            "count": len(errors), "mae": mae, "persistence_mae": baseline,
            "mae_skill_vs_persistence": 1 - mae / baseline if baseline > 0 else None,
            "direction_accuracy": statistics.mean(directions),
            "first_issued_at": min(seen).isoformat(),
            "last_issued_at": max(seen).isoformat(),
            "horizon_bars": 1, "orders_enabled": False,
            "limitations": "Operator-asserted issuance; no proof of out-of-sample generation, data completeness or future accuracy."}

def read_forecasts(path):
    path = Path(path)
    if path.stat().st_size > 20_000_000:
        raise ValueError("forecast file too large")
    with path.open(encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        required = {"issued_at", "target_at", "prediction"}
        if not reader.fieldnames or len(reader.fieldnames) != 3 or set(reader.fieldnames) != required:
            raise ValueError("expected issued_at,target_at,prediction")
        records = []
        for row in reader:
            if None in row or any(row[k] is None for k in required):
                raise ValueError("malformed forecast row")
            records.append(row)
            if len(records) > 100000:
                raise ValueError("too many forecasts")
        return records

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--csv", required=True, help="Authorized closed OHLCV dataset")
    parser.add_argument("--forecasts", required=True, help="Reviewed next-bar forecast CSV")
    args = parser.parse_args()
    try:
        result = score_forecasts(load_bars(args.csv), read_forecasts(args.forecasts))
        print(json.dumps(result, allow_nan=False, indent=2))
    except (OSError, ValueError, TypeError, KeyError, OverflowError, AttributeError):
        parser.error("invalid or misaligned historical inputs")

if __name__ == "__main__":
    main()
