"""Score immutable, previously issued CI research forecasts against later closed candles."""
import argparse
import json
import math
import pathlib
import time
import urllib.request

SYMBOLS = ("BTCUSDT", "ETHUSDT", "SOLUSDT")
STEP = 3600000

def positive(value):
    n = float(value)
    if not math.isfinite(n) or n <= 0:
        raise ValueError("invalid price")
    return n

def score(record, candle, now, artifact_created):
    symbol = record["symbol"]
    last = int(record["last_closed_at_ms"])
    issued = int(record["issued_at_ms"])
    captured = int(record["capture_at_ms"])
    target = int(record["target_close_at_ms"])
    if symbol not in SYMBOLS or target != last + STEP:
        raise ValueError("unexpected instrument or horizon")
    if not last < captured <= issued <= artifact_created < target < now:
        raise ValueError("forecast was not archived before target close, or target is not closed")
    if int(candle[0]) != last + 1 or int(candle[6]) != target:
        raise ValueError("target candle mismatch")
    forecast = record["forecast"]
    gate = forecast["quality_gate"]
    actual = positive(candle[4])
    reference = positive(gate["reference_close"])
    model = positive(forecast["next_bar_estimate"])
    selected = positive(gate["selected_estimate"])
    status = gate["status"]
    if status not in ("persistence_no_validated_edge", "model_research_only"):
        raise ValueError("unknown quality gate status")
    expected = reference if status == "persistence_no_validated_edge" else model
    if not math.isclose(selected, expected, rel_tol=1e-10, abs_tol=1e-10):
        raise ValueError("selection mismatch")
    return {"symbol": symbol, "issued_at_ms": issued,
            "target_close_at_ms": target, "actual": actual,
            "gate_status": status, "raw_model_absolute_error": abs(model-actual),
            "selected_absolute_error": abs(selected-actual),
            "persistence_absolute_error": abs(reference-actual)}

def fetch_target(symbol, start, end):
    if symbol not in SYMBOLS:
        raise ValueError("unknown symbol")
    url = f"https://data-api.binance.vision/api/v3/klines?symbol={symbol}&interval=1h&startTime={start}&endTime={end}&limit=1"
    with urllib.request.urlopen(url, timeout=20) as response:
        if response.status != 200:
            raise ValueError("market data unavailable")
        payload = response.read(64001)
    if len(payload) > 64000:
        raise ValueError("oversized response")
    rows = json.loads(payload)
    if not isinstance(rows, list) or len(rows) != 1:
        raise ValueError("expected one target candle")
    return rows[0]

def main():
    p = argparse.ArgumentParser()
    p.add_argument("evaluation", type=pathlib.Path)
    p.add_argument("--artifact-created-ms", type=int, required=True)
    p.add_argument("--output", type=pathlib.Path, required=True)
    args = p.parse_args()
    data = json.loads(args.evaluation.read_text())
    if data["status"] != "retrospective_public_market_validation" or data["interval"] != "1h":
        raise ValueError("unexpected evaluation format")
    records = data["reports"]
    if sorted(r["symbol"] for r in records) != sorted(SYMBOLS):
        raise ValueError("unexpected report set")
    result = []
    for r in records:
        last, target = int(r["last_closed_at_ms"]), int(r["target_close_at_ms"])
        now = int(time.time()*1000)
        if not last < int(r["capture_at_ms"]) <= int(r["issued_at_ms"]) <= args.artifact_created_ms < target < now:
            raise ValueError("not yet scoreable or not archived before close")
        candle = fetch_target(r["symbol"], last+1, target)
        result.append(score(r, candle, now, args.artifact_created_ms))
    output = {"status": "prospective_single_window_observations",
              "sample_count": len(result), "generalized_accuracy_verified": False,
              "orders_enabled": False, "reports": result}
    args.output.write_text(json.dumps(output, indent=2))
    print(json.dumps(output, indent=2))

if __name__ == "__main__":
    main()
