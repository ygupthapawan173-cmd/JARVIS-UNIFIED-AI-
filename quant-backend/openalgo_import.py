"""Import operator-authorized OpenAlgo market-data response exports.
No API keys, broker sessions, network requests, or order execution.
"""
import argparse
import csv
import json
import math
import os
from datetime import datetime, timezone, timedelta
from pathlib import Path
from tempfile import NamedTemporaryFile
from quant_core import load_bars, utc
from report_service import SYMBOL
from prepare_reports import write_report

def read_export(path):
    p=Path(path)
    if p.stat().st_size>20_000_000: raise ValueError("export too large")
    obj=json.loads(p.read_text(encoding="utf-8"))
    if not isinstance(obj,dict) or obj.get("status")!="success":
        raise ValueError("unsuccessful OpenAlgo response")
    return obj["data"]

def stamp(value):
    if type(value) in (int,float):
        if not math.isfinite(value) or not 0<value<10_000_000_000:
            raise ValueError("expected Unix seconds")
        return datetime.fromtimestamp(value,timezone.utc)
    return utc(value)

def history_rows(data,interval_minutes,now):
    """Operator declares that exported timestamps mark candle opens."""
    if interval_minutes not in (1,3,5,10,15,30,60) or not isinstance(data,list) or not 60<=len(data)<=100000:
        raise ValueError("invalid history or interval")
    result=[]
    for item in data:
        at=stamp(item["timestamp"])+timedelta(minutes=interval_minutes)
        if at>now: continue
        o,h,l,c,v=(float(item[k]) for k in ("open","high","low","close","volume"))
        if not all(math.isfinite(x) for x in (o,h,l,c,v)) or min(o,h,l,c)<=0 or v<0 or h<max(o,c) or l>min(o,c):
            raise ValueError("invalid candle")
        if result and at<=result[-1][0]: raise ValueError("unordered or duplicate candle")
        result.append((at,o,h,l,c,v))
    if len(result)<60: raise ValueError("insufficient closed history")
    return result

def quote_record(data,market,symbol,as_of,now):
    """An externally supplied observation timestamp is required; always delayed/unverified."""
    at=utc(as_of)
    if at>now: raise ValueError("future observation")
    price=float(data["ltp"])
    if not math.isfinite(price) or price<=0: raise ValueError("invalid quote")
    return {"market":market,"symbol":symbol,"currency":"INR","price":price,
            "as_of":at.isoformat(),"source":"OpenAlgo authorized export; operator timestamp",
            "delayed":True}

def publish(path,writer,validate=None):
    path.parent.mkdir(parents=True,exist_ok=True)
    temp=None
    try:
        with NamedTemporaryFile(mode="w",encoding="utf-8",newline="",dir=path.parent,delete=False) as f:
            temp=Path(f.name)
            writer(f)
        if validate: validate(temp)
        os.link(temp,path) # no silent overwrite
    finally:
        if temp is not None: temp.unlink(missing_ok=True)

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--market",choices=("NSE","BSE"),required=True)
    p.add_argument("--symbol",required=True)
    p.add_argument("--export",required=True)
    mode=p.add_mutually_exclusive_group(required=True)
    mode.add_argument("--history-open-minutes",type=int)
    mode.add_argument("--quote-observed-at",help="Operator-provided ISO timezone-aware observation timestamp")
    a=p.parse_args()
    if not SYMBOL.fullmatch(a.symbol) or a.symbol in {".",".."}: p.error("invalid symbol")
    root=Path(a.data).resolve(strict=True)
    data=read_export(a.export)
    now=datetime.now(timezone.utc)
    if a.history_open_minutes is not None:
        rows=history_rows(data,a.history_open_minutes,now)
        path=(root/a.market/(a.symbol+".csv")).resolve()
        if not path.is_relative_to(root): p.error("invalid destination")
        def writer(f):
            w=csv.writer(f);w.writerow(["timestamp","open","high","low","close","volume"])
            w.writerows((r[0].isoformat(),*r[1:]) for r in rows)
        publish(path,writer,load_bars)
        output={"as_of":rows[-1][0].isoformat(),"status":"authorized_export_import",
                "bars":len(rows),"interval_minutes":a.history_open_minutes,"live":False}
        print(write_report(root,a.market,a.symbol,"openalgo",output,"market-data response format",
            "Operator-authorized OpenAlgo history export",
            f"Imported {len(rows)} closed historical bars. Instrument identity and timestamp semantics asserted by operator; not live data."))
    else:
        row=quote_record(data,a.market,a.symbol,a.quote_observed_at,now)
        path=(root/"quotes"/a.market/(a.symbol+".json")).resolve()
        if not path.is_relative_to(root): p.error("invalid destination")
        publish(path,lambda f:json.dump(row,f,allow_nan=False))
        print(path)

if __name__=="__main__": main()
