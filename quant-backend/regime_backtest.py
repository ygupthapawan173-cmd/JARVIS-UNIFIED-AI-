"""Offline, read-only walk-forward backtester, market regime classifier, and headline sentiment scorer.
No broker, live execution, or order placement."""

import math
import statistics


def classify_regime(closes):
    """Classify price series into TRENDING_UP, TRENDING_DOWN, HIGH_VOLATILITY, or SIDEWAYS."""
    if len(closes) < 25:
        return {"regime": "INSUFFICIENT_DATA", "vol": 0.0, "trend": 0.0}
    rets = [b / a - 1.0 for a, b in zip(closes[-21:-1], closes[-20:]) if a > 0]
    vol = statistics.stdev(rets) if len(rets) >= 2 else 0.0
    sma_fast = statistics.mean(closes[-10:])
    sma_slow = statistics.mean(closes[-25:])
    trend = (sma_fast / sma_slow - 1.0) if sma_slow > 0 else 0.0
    if vol >= 0.03:
        regime = "HIGH_VOLATILITY"
    elif trend >= 0.015:
        regime = "TRENDING_UP"
    elif trend <= -0.015:
        regime = "TRENDING_DOWN"
    else:
        regime = "SIDEWAYS"
    return {"regime": regime, "vol": round(vol, 6), "trend": round(trend, 6)}


def _fold_return(closes, start_idx, end_idx, fast_n, slow_n, cost):
    cash, units, peak, max_dd = 1.0, 0.0, 1.0, 0.0
    wins, closed_trades = 0, 0
    entry_price = 0.0
    for i in range(start_idx, end_idx):
        if i < slow_n:
            continue
        sig = statistics.mean(closes[i - fast_n:i]) > statistics.mean(closes[i - slow_n:i])
        px = closes[i]
        if sig and not units:
            units, cash = cash * (1.0 - cost) / px, 0.0
            entry_price = px
        elif not sig and units:
            cash, units = units * px * (1.0 - cost), 0.0
            closed_trades += 1
            if px * (1.0 - cost) > entry_price * (1.0 + cost):
                wins += 1
        equity = cash + units * px
        peak = max(peak, equity)
        max_dd = max(max_dd, 1.0 - equity / peak)
    if units:
        px = closes[end_idx - 1]
        cash = units * px * (1.0 - cost)
        closed_trades += 1
        if px * (1.0 - cost) > entry_price * (1.0 + cost):
            wins += 1
    return cash - 1.0, max_dd, wins, closed_trades


def walk_forward_backtest(rows, train_window=40, test_window=20, fee_bps=10):
    """Out-of-sample walk-forward evaluation over closed OHLCV bars (research only)."""
    if len(rows) < train_window + test_window:
        raise ValueError("need at least train_window + test_window bars")
    if not math.isfinite(fee_bps) or not 0 <= fee_bps <= 1000:
        raise ValueError("invalid cost")
    cost = fee_bps / 10000.0
    closes = [r[4] for r in rows]
    candidates = ((5, 20), (10, 30), (15, 35))

    equity = 1.0
    fold_returns = []
    worst_dd = 0.0
    total_wins, total_trades = 0, 0

    pos = train_window
    while pos + test_window <= len(closes):
        best_pair = candidates[0]
        best_train = -1e9
        for fast_n, slow_n in candidates:
            if slow_n >= train_window:
                continue
            tr_ret, _, _, _ = _fold_return(closes, pos - train_window + slow_n, pos, fast_n, slow_n, cost)
            if tr_ret > best_train:
                best_train = tr_ret
                best_pair = (fast_n, slow_n)

        te_ret, te_dd, wins, trades = _fold_return(closes, pos, pos + test_window, best_pair[0], best_pair[1], cost)
        equity *= (1.0 + te_ret)
        fold_returns.append(te_ret)
        worst_dd = max(worst_dd, te_dd)
        total_wins += wins
        total_trades += trades
        pos += test_window

    sharpe_proxy = 0.0
    if len(fold_returns) >= 2:
        sd = statistics.stdev(fold_returns)
        if sd > 0:
            sharpe_proxy = (statistics.mean(fold_returns) / sd) * math.sqrt(len(fold_returns))

    return {
        "status": "retrospective_walk_forward_research",
        "orders_enabled": False,
        "folds": len(fold_returns),
        "compound_return": round(equity - 1.0, 6),
        "max_drawdown": round(worst_dd, 6),
        "sharpe_proxy": round(sharpe_proxy, 4),
        "win_rate": round(total_wins / total_trades, 4) if total_trades else None,
        "closed_trades": total_trades,
        "regime": classify_regime(closes),
    }


_POS_WORDS = {"beat", "growth", "surge", "rally", "profit", "upgrade", "bullish", "strong", "gain", "record"}
_NEG_WORDS = {"loss", "miss", "drop", "crash", "downgrade", "bearish", "fraud", "probe", "debt", "decline"}


def headline_sentiment(headlines):
    """Score financial headline polarity deterministically in [-1.0, +1.0]."""
    if not headlines:
        return {"count": 0, "score": 0.0, "label": "NEUTRAL"}
    pos, neg = 0, 0
    for h in headlines:
        words = {w.strip(".,!?:;\"'()").lower() for w in str(h).split()}
        pos += len(words & _POS_WORDS)
        neg += len(words & _NEG_WORDS)
    total = pos + neg
    score = (pos - neg) / total if total else 0.0
    label = "POSITIVE" if score > 0.15 else "NEGATIVE" if score < -0.15 else "NEUTRAL"
    return {"count": len(headlines), "score": round(score, 4), "label": label}
