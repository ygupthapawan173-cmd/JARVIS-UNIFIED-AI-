"""Optional native Cryptofeed public closed-candle collector.
Run explicitly in a separate reviewed Cryptofeed environment; no private channels.
Outputs a new append-only CSV capture for operator validation/import.
"""
import argparse
import csv
import math
import re
from datetime import datetime, timezone
from pathlib import Path

def candle_row(candle, symbol, interval, now):
    if candle.symbol!=symbol or candle.interval!=interval or not candle.closed:
        return None
    at=float(candle.stop)
    if not math.isfinite(at) or at<=0 or at>now: return None
    o,hi,lo,c,v=map(float,(candle.open,candle.high,candle.low,candle.close,candle.volume))
    if not all(math.isfinite(x) for x in (o,hi,lo,c,v)) or min(o,hi,lo,c)<=0 or v<0 or hi<max(o,c) or lo>min(o,c):
        return None
    return (datetime.fromtimestamp(at,timezone.utc).isoformat(),o,hi,lo,c,v)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--symbol",required=True,help="Normalized spot pair, e.g. BTC-USDT")
    p.add_argument("--interval",choices=("15m","1h","1d"),default="1h")
    p.add_argument("--output",required=True,help="New capture CSV; never overwrites")
    a=p.parse_args()
    if not re.fullmatch(r"[A-Z0-9]{1,12}-[A-Z0-9]{1,12}",a.symbol): p.error("invalid spot pair")
    from cryptofeed import FeedHandler
    from cryptofeed.exchanges import Binance
    from cryptofeed.defines import CANDLES
    path=Path(a.output)
    with path.open("x",encoding="utf-8",newline="") as f:
        writer=csv.writer(f)
        writer.writerow(["timestamp","open","high","low","close","volume"])
        f.flush()
        last=""
        async def on_candle(candle, receipt_timestamp):
            nonlocal last
            row=candle_row(candle,a.symbol,a.interval,datetime.now(timezone.utc).timestamp())
            if row is None or row[0]<=last: return
            writer.writerow(row)
            f.flush()
            last=row[0]
        feed=FeedHandler()
        feed.add_feed(Binance(symbols=[a.symbol],channels=[CANDLES],candle_interval=a.interval,
                              candle_closed_only=True,callbacks={CANDLES:on_candle}))
        feed.run()

if __name__=="__main__": main()
