"""Explicit operator-run precomputation of native research evidence.
No live orders, automatic dependency installation, subprocesses or remote code loading.
"""
import argparse
import importlib.metadata
import json
import os
from pathlib import Path
from tempfile import NamedTemporaryFile
from quant_core import load_bars, MARKETS
from engine_bridge import chronos_forecast, qlib_history, read_report
from report_service import SYMBOL

def write_report(root, market, symbol, engine, output, version, source, summary):
    if market not in MARKETS or not SYMBOL.fullmatch(symbol) or symbol in {".",".."}:
        raise ValueError("invalid instrument")
    if engine not in {"chronos","qlib","nautilustrader","finrl","rd-agent","tradingagents","openalgo"}:
        raise ValueError("unsupported native adapter")
    root=Path(root).resolve(strict=True)
    dest=(root/"reports"/engine/market/(symbol+".json")).resolve()
    if not dest.is_relative_to(root):
        raise ValueError("invalid destination")
    data={"engine":engine,"market":market,"symbol":symbol,"as_of":output["as_of"],
          "version":version,"source":source,"summary":summary,"native_output":output}
    dest.parent.mkdir(parents=True,exist_ok=True)
    temp=None
    try:
        with NamedTemporaryFile(mode="w",encoding="utf-8",dir=dest.parent,delete=False) as f:
            temp=Path(f.name)
            json.dump(data,f,allow_nan=False)
        read_report(temp,engine,market,symbol,output["as_of"])
        os.replace(temp,dest)
    finally:
        if temp is not None: temp.unlink(missing_ok=True)
    return dest

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--market",required=True,choices=sorted(MARKETS))
    p.add_argument("--symbol",required=True)
    p.add_argument("--chronos-model")
    p.add_argument("--qlib-provider")
    a=p.parse_args()
    if not a.chronos_model and not a.qlib_provider: p.error("choose at least one local adapter")
    if not SYMBOL.fullmatch(a.symbol) or a.symbol in {".",".."}: p.error("invalid symbol")
    root=Path(a.data).resolve(strict=True)
    path=(root/a.market/(a.symbol+".csv")).resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size>20_000_000: p.error("invalid dataset")
    rows=load_bars(path)
    at=rows[-1][0].isoformat()
    if a.chronos_model:
        out=chronos_forecast(rows,a.chronos_model)
        summary="Uncalibrated next-bar forecast quantiles: "+", ".join(f"{k}={out[k]:.6g}" for k in ("q10","q50","q90"))+". Not a trade signal."
        print(write_report(root,a.market,a.symbol,"chronos",out,importlib.metadata.version("chronos-forecasting"),"Local Chronos model; historical CSV",summary))
    if a.qlib_provider:
        out=qlib_history(a.qlib_provider,a.symbol,rows[0][0].date().isoformat(),rows[-1][0].date().isoformat())
        out["as_of"]=at
        if out["rows"]<=0: raise ValueError("Qlib dataset returned no rows")
        print(write_report(root,a.market,a.symbol,"qlib",out,importlib.metadata.version("pyqlib"),"Local Qlib data provider",f"Read {out['rows']} historical data rows. No trained model prediction."))

if __name__=="__main__": main()
