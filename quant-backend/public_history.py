"""Operator-triggered public spot history import. No credentials or order routes."""
import argparse
import csv
import json
import math
import os
import re
from datetime import datetime, timezone
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.parse import urlencode
from urllib.request import urlopen
from quant_core import load_bars

INTERVALS={"15m":900000,"1h":3600000,"1d":86400000}

def parse_candles(items,interval,now_ms):
    if interval not in INTERVALS or not isinstance(items,list) or len(items)>1000:
        raise ValueError("invalid candle response")
    result=[]
    previous=None
    for a in items:
        if not isinstance(a,list) or len(a)<7: raise ValueError("invalid candle")
        start,end=int(a[0]),int(a[6])
        if start<=0 or end-start+1!=INTERVALS[interval]: raise ValueError("invalid interval")
        if previous is not None and start!=previous+1: raise ValueError("missing or duplicate candle")
        previous=end
        if end>=now_ms: continue
        o,hi,lo,c,v=map(float,a[1:6])
        if not all(math.isfinite(x) for x in (o,hi,lo,c,v)) or min(o,hi,lo,c)<=0 or v<0 or hi<max(o,c) or lo>min(o,c):
            raise ValueError("invalid OHLCV")
        at=datetime.fromtimestamp(end/1000,timezone.utc).isoformat()
        result.append((at,o,hi,lo,c,v))
    if len(result)<60: raise ValueError("insufficient closed history")
    return result

def import_history(root,symbol,interval,limit):
    if not re.fullmatch(r"[A-Z0-9]{1,24}",symbol) or interval not in INTERVALS or not 61<=limit<=1000:
        raise ValueError("invalid request")
    folder=Path(root).resolve(strict=True)
    dest=(folder/"CRYPTO"/(symbol+".csv")).resolve()
    if not dest.is_relative_to(folder): raise ValueError("invalid destination")
    # Explicit one-shot import; never replaces an existing dataset silently.
    if dest.exists(): raise FileExistsError("dataset exists; archive it explicitly before importing another interval")
    query=urlencode({"symbol":symbol,"interval":interval,"limit":limit})
    with urlopen("https://data-api.binance.vision/api/v3/klines?"+query,timeout=15) as response:
        if response.geturl().split("?")[0]!="https://data-api.binance.vision/api/v3/klines":
            raise ValueError("unexpected endpoint")
        payload=response.read(2_000_001)
    if len(payload)>2_000_000: raise ValueError("oversized response")
    rows=parse_candles(json.loads(payload),interval,int(datetime.now(timezone.utc).timestamp()*1000))
    dest.parent.mkdir(parents=True,exist_ok=True)
    temp=None
    try:
        with NamedTemporaryFile(mode="w",encoding="utf-8",newline="",dir=dest.parent,delete=False) as f:
            temp=Path(f.name)
            writer=csv.writer(f)
            writer.writerow(["timestamp","open","high","low","close","volume"])
            writer.writerows(rows)
        load_bars(temp)
        # Atomic no-overwrite publication.
        os.link(temp,dest)
    finally:
        if temp is not None: temp.unlink(missing_ok=True)
    return dest,len(rows)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--symbol",required=True)
    p.add_argument("--interval",choices=sorted(INTERVALS),default="1h")
    p.add_argument("--limit",type=int,default=300)
    a=p.parse_args()
    path,count=import_history(a.data,a.symbol,a.interval,a.limit)
    print(f"{count} closed public spot candles ({a.interval}) saved: {path}")

if __name__=="__main__": main()
