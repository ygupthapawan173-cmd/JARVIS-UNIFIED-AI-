"""Optional native RD-Agent FactorTask metadata and reviewed historical factor audit.
No autonomous experiment loop, generated code execution, remote model access or orders.
"""
import argparse
import csv
import importlib.metadata
import json
import math
import statistics
from pathlib import Path
from quant_core import MARKETS, load_bars, utc
from report_service import SYMBOL
from prepare_reports import write_report

def definition(path):
    p=Path(path)
    if p.stat().st_size>16000: raise ValueError("definition too large")
    data=json.loads(p.read_text(encoding="utf-8"))
    if not isinstance(data,dict): raise ValueError("expected definition object")
    for k in ("name","description","formulation"):
        if not isinstance(data.get(k),str) or not data[k].strip() or len(data[k])>1500:
            raise ValueError("invalid factor metadata")
    variables=data.get("variables")
    if not isinstance(variables,dict) or len(variables)>32 or any(
        not isinstance(k,str) or len(k)>80 or not isinstance(v,str) or len(v)>300
        for k,v in variables.items()):
        raise ValueError("invalid variable descriptions")
    return {k:data[k] for k in ("name","description","formulation","variables")}

def native_task(data):
    from rdagent.components.coder.factor_coder.factor import FactorTask
    task=FactorTask(factor_name=data["name"],factor_description=data["description"],
                    factor_formulation=data["formulation"],variables=data["variables"])
    return str(task.get_task_information())[:4000]

def audit(rows, path):
    """Compare reviewed, timestamped factor values with subsequent close returns.
    Availability time must not be later than the signal bar. No fitting or
    execution of the submitted factor formula. Input provenance is operator supplied.
    """
    p=Path(path)
    if p.stat().st_size>10_000_000: raise ValueError("factor file too large")
    aligned={row[0]:(row[4],rows[i+1][4]) for i,row in enumerate(rows[:-1])}
    x,y=[],[]
    last=None
    with p.open(encoding="utf-8",newline="") as f:
        for item in csv.DictReader(f):
            at=utc(item["timestamp"]); available=utc(item["available_at"])
            value=float(item["value"])
            if (last is not None and at<=last) or at not in aligned or available>at or not math.isfinite(value):
                raise ValueError("misaligned, future, duplicate or invalid observation")
            last=at
            current,next_close=aligned[at]
            outcome=next_close/current-1
            if not math.isfinite(outcome): raise ValueError("invalid outcome")
            x.append(value);y.append(outcome)
    if len(x)<30: raise ValueError("need 30 aligned observations")
    corr=statistics.correlation(x,y) if min(x)!=max(x) and min(y)!=max(y) else None
    if corr is not None and not math.isfinite(corr): raise ValueError("invalid correlation")
    return {"observations":len(x),"next_close_pearson":corr,
            "factor_fitted":False,"availability_asserted_by_operator":True,
            "limitations":"Historical association, not causal proof, out-of-sample validation or live forecast."}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--market",choices=sorted(MARKETS),required=True)
    p.add_argument("--symbol",required=True)
    p.add_argument("--definition",required=True)
    p.add_argument("--factor-values",required=True)
    a=p.parse_args()
    if not SYMBOL.fullmatch(a.symbol) or a.symbol in {".",".."}: p.error("invalid symbol")
    root=Path(a.data).resolve(strict=True)
    path=(root/a.market/(a.symbol+".csv")).resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size>20_000_000: p.error("invalid dataset")
    rows=load_bars(path)
    data=definition(a.definition)
    task=native_task(data)
    result=audit(rows,a.factor_values)
    output={"as_of":rows[-1][0].isoformat(),"status":"native_task_metadata_review",
            "task":task,"metrics":result,"generated_code_executed":False}
    summary=f"RD-Agent FactorTask metadata; {result['observations']} aligned reviewed observations, historical next-close Pearson={result['next_close_pearson']}. No autonomous experiment or verified forecast."
    print(write_report(root,a.market,a.symbol,"rd-agent",output,
        importlib.metadata.version("rdagent"),"Local RD-Agent FactorTask; operator-reviewed factor CSV",summary))

if __name__=="__main__": main()
