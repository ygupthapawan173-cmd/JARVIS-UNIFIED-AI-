"""Offline, read-only research primitives. No broker, order or credential handling."""
import csv
import math
import statistics
from datetime import datetime, timezone
from pathlib import Path

ENGINES = ("qlib", "rd-agent", "chronos", "tradingagents", "nautilustrader",
           "finrl", "cryptofeed", "openalgo")
MARKETS = {"NSE", "BSE", "CRYPTO"}

def utc(value):
    dt = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if dt.tzinfo is None:
        raise ValueError("timezone required")
    return dt.astimezone(timezone.utc)

def load_bars(path):
    rows = []
    with Path(path).open(encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f):
            at = utc(r["timestamp"])
            values = [float(r[k]) for k in ("open", "high", "low", "close", "volume")]
            o, hi, lo, c, v = values
            if not all(math.isfinite(x) for x in values) or min(o, hi, lo, c) <= 0 or v < 0 or hi < max(o, c) or lo > min(o, c):
                raise ValueError("invalid OHLCV")
            if at > datetime.now(timezone.utc) or (rows and at <= rows[-1][0]):
                raise ValueError("timestamps must be closed, increasing and unique")
            rows.append((at, o, hi, lo, c, v))
            if len(rows) > 100000:
                raise ValueError("dataset too large")
    if len(rows) < 60:
        raise ValueError("need at least 60 closed bars")
    return rows

def indicators(rows):
    c = [r[4] for r in rows]
    returns = [b/a-1 for a,b in zip(c,c[1:])]
    changes = [b-a for a,b in zip(c[-15:-1],c[-14:])]
    gains = sum(max(x,0) for x in changes)/14
    losses = sum(max(-x,0) for x in changes)/14
    rsi = 50 if gains == losses == 0 else 100 if losses == 0 else 100-100/(1+gains/losses)
    return {"last_close":c[-1], "sma20":statistics.mean(c[-20:]),
            "sma50":statistics.mean(c[-50:]), "rsi14_simple":rsi,
            "return_volatility20_per_bar":statistics.stdev(returns[-20:]),
            "as_of":rows[-1][0].isoformat()}

def replay(rows, fee_bps=10):
    """Fixed SMA rule, signal at close, next open execution; no fitting/test leakage.
    Long/flat paper benchmark only. No live orders, no claimed fill accuracy."""
    if not math.isfinite(fee_bps) or not 0 <= fee_bps <= 1000:
        raise ValueError("invalid cost")
    cost = fee_bps/10000
    cash, units, peak, max_dd, trades = 1.0, 0.0, 1.0, 0.0, 0
    closes = [r[4] for r in rows]
    start = rows[50][1]
    for i in range(50, len(rows)):
        signal = statistics.mean(closes[i-20:i]) > statistics.mean(closes[i-50:i])
        op, close = rows[i][1], rows[i][4]
        if signal and not units:
            units, cash = cash*(1-cost)/op, 0.0
            trades += 1
        elif not signal and units:
            cash, units = units*op*(1-cost), 0.0
            trades += 1
        value = cash + units*close
        peak = max(peak, value)
        max_dd = max(max_dd, 1-value/peak)
    end = cash + units*closes[-1]*(1-cost)
    return {"paper_return":end-1, "buy_hold_net":closes[-1]/start*(1-cost)**2-1,
            "max_drawdown_mark_to_market":max_dd, "trade_events":trades,
            "cost_bps_each_side":fee_bps, "evaluation_bars":len(rows)-50,
            "limitations":"Fixed benchmark; no intrabar fills, liquidity, corporate actions or live performance."}

def evaluate_predictions(pairs):
    """Explicit timestamp-aligned realized observations; external reports are not verified forecasts."""
    if not pairs: return {"count":0, "mae":None, "direction_accuracy":None}
    error, correct = [], 0
    for p in pairs:
        before, prediction, actual = (float(p[k]) for k in ("reference","prediction","actual"))
        if not all(math.isfinite(x) and x > 0 for x in (before,prediction,actual)):
            raise ValueError("invalid prediction")
        if utc(p["issued_at"]) >= utc(p["realized_at"]):
            raise ValueError("outcome must follow prediction")
        error.append(abs(prediction-actual))
        correct += (prediction>before)-(prediction<before) == (actual>before)-(actual<before)
    return {"count":len(error),"mae":statistics.mean(error),"direction_accuracy":correct/len(error)}
