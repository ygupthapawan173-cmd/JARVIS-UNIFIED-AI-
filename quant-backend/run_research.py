"""Run on a workstation with authorized historical CSV data. No web server required."""
import argparse
import json
from quant_core import load_bars, indicators, replay, MARKETS
from engine_bridge import inventory, chronos_forecast, qlib_history, read_report

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--csv",required=True)
    p.add_argument("--market",choices=sorted(MARKETS),required=True)
    p.add_argument("--symbol",required=True)
    p.add_argument("--fee-bps",type=float,default=10)
    p.add_argument("--chronos-model")
    p.add_argument("--qlib-provider")
    p.add_argument("--report",action="append",default=[],help="engine=path to reviewed JSON")
    a=p.parse_args()
    rows=load_bars(a.csv)
    output={"schema":1,"status":"historical_research","market":a.market,"symbol":a.symbol,
            "metrics":indicators(rows),"paper_benchmark":replay(rows,a.fee_bps),
            "engines":inventory(),"evidence":[],"orders_enabled":False}
    for spec in a.report:
        name,path=spec.split("=",1)
        output["evidence"].append(read_report(path,name,a.market,a.symbol,output["metrics"]["as_of"]))
    if a.chronos_model:
        output["evidence"].append(chronos_forecast(rows,a.chronos_model))
    if a.qlib_provider:
        output["evidence"].append(qlib_history(a.qlib_provider,a.symbol,rows[0][0].date().isoformat(),rows[-1][0].date().isoformat()))
    print(json.dumps(output,allow_nan=False,indent=2))

if __name__=="__main__": main()
