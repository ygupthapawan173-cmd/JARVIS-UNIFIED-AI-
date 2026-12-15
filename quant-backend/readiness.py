"""Operator-run local readiness diagnostic; does not install, connect or trade."""
import argparse
import json
import os
from pathlib import Path

from engine_bridge import inventory, read_report
from quant_core import ENGINES, MARKETS, load_bars
from report_service import SYMBOL, quote_for

INPUT_ERRORS = (OSError, ValueError, TypeError, KeyError, AttributeError,
                OverflowError, RecursionError, RuntimeError)

def inspect_readiness(root, market, symbol, token_configured=False):
    if market not in MARKETS or not SYMBOL.fullmatch(symbol) or symbol in {".", ".."}:
        raise ValueError("invalid instrument")
    root = Path(root).resolve(strict=True)
    if not root.is_dir():
        raise ValueError("data directory required")
    installed = inventory()
    history = {"status": "missing_or_invalid", "bars": 0, "as_of": None}
    try:
        path = (root / market / (symbol + ".csv")).resolve(strict=True)
        if not path.is_relative_to(root) or not path.is_file() or path.stat().st_size > 20_000_000:
            raise ValueError("invalid dataset")
        rows = load_bars(path)
        history = {"status": "valid_local_history", "bars": len(rows),
                   "as_of": rows[-1][0].isoformat()}
    except INPUT_ERRORS:
        pass
    engines = {}
    for engine in ENGINES:
        report_status = "no_validated_history" if not history["as_of"] else "missing_or_invalid"
        if history["as_of"]:
            try:
                path = (root / "reports" / engine / market / (symbol + ".json")).resolve(strict=True)
                if not path.is_relative_to(root) or not path.is_file():
                    raise ValueError("invalid report path")
                read_report(path, engine, market, symbol, history["as_of"])
                report_status = "imported_unverified"
            except INPUT_ERRORS:
                pass
        engines[engine] = {"package_present": installed[engine]["package_present"],
                           "report_status": report_status, "runtime_verified": False,
                           "connected": False}
    quote = {"status": "not_supported" if market == "CRYPTO" else "missing_or_invalid"}
    if market != "CRYPTO":
        try:
            data = quote_for(root, market, symbol)
            quote = {"status": "local_snapshot", "delayed": data["delayed"],
                     "quote_at_ms": data["quote_at_ms"], "live_feed_verified": False}
        except INPUT_ERRORS:
            pass
    return {"schema": 1, "market": market, "symbol": symbol,
            "history": history, "quote": quote, "engines": engines,
            "package_present_count": sum(x["package_present"] for x in engines.values()),
            "imported_report_count": sum(x["report_status"] == "imported_unverified" for x in engines.values()),
            "runtime_verified_count": 0, "connected_count": 0,
            "service_token_configured": bool(token_configured),
            "remote_service_verified": False, "orders_enabled": False}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", required=True)
    parser.add_argument("--market", required=True, choices=sorted(MARKETS))
    parser.add_argument("--symbol", required=True)
    args = parser.parse_args()
    try:
        result = inspect_readiness(args.data, args.market, args.symbol,
                                   len(os.environ.get("QUANT_REPORT_TOKEN", "")) >= 24)
    except INPUT_ERRORS:
        parser.error("invalid data directory or instrument")
    print(json.dumps(result, indent=2, allow_nan=False))

if __name__ == "__main__":
    main()
