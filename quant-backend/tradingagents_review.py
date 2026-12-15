"""Operator-invoked TradingAgents CLI research and source-reviewed report transport.

Uses the documented v1 JSONL protocol of the Node.js CLI. No broker routes,
automatic login, credential copying, or model-generated commands.
"""
import argparse
import json
import os
import shutil
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from datetime import date
from quant_core import MARKETS, load_bars
from report_service import SYMBOL
from prepare_reports import write_report

MAX_BYTES=4_000_000

def question_for(market,symbol,cutoff):
    return (f"Research {market} instrument {symbol} using evidence dated no later than "
            f"{cutoff}. Describe historical market context, uncertainties and risks. "
            "Identify unavailable data explicitly. Cite sources with dates. No orders, "
            "trade instructions, portfolio allocations or claims of verified predictive accuracy.")

def parse_events(path,expected_question,cutoff):
    p=Path(path)
    if p.stat().st_size>MAX_BYTES: raise ValueError("event file too large")
    session=turn=None
    version=model=None
    answer=None
    sources=None
    prior=-1
    with p.open(encoding="utf-8") as f:
        for line in f:
            if not line.strip(): continue
            envelope=json.loads(line)
            if not isinstance(envelope,dict) or envelope.get("v")!=1:
                raise ValueError("unsupported event protocol")
            seq=envelope.get("seq")
            if type(seq) is not int or seq<=prior: raise ValueError("unordered event")
            prior=seq
            sid=envelope.get("session")
            if not isinstance(sid,str) or not sid: raise ValueError("missing session")
            if session is None: session=sid
            if sid!=session: raise ValueError("mixed sessions")
            event=envelope.get("event")
            if not isinstance(event,dict): raise ValueError("invalid event")
            kind=event.get("type")
            if kind=="session.started":
                version=event.get("version"); model=event.get("model")
            if kind=="turn.started" and not envelope.get("parent"):
                if turn is not None or event.get("question")!=expected_question:
                    raise ValueError("unexpected research request")
                turn=envelope.get("turn")
                if not isinstance(turn,str) or not turn: raise ValueError("missing turn")
            if kind in {"turn.failed","turn.cancelled","question.asked"} and not envelope.get("parent"):
                raise ValueError("incomplete research run")
            if kind=="turn.completed" and not envelope.get("parent"):
                if turn is None or envelope.get("turn")!=turn or answer is not None:
                    raise ValueError("unexpected completed turn")
                answer=event.get("answer")
                sources=event.get("sources")
                if event.get("missingCitations"): raise ValueError("unresolved citations")
    if not all(isinstance(x,str) and x.strip() for x in (version,model,answer)):
        raise ValueError("missing complete answer or runtime metadata")
    if not isinstance(sources,list) or not 1<=len(sources)<=100:
        raise ValueError("missing or oversized source list")
    checked=[]
    for item in sources:
        if not isinstance(item,dict): raise ValueError("invalid source")
        if not all(isinstance(item.get(k),str) and item[k].strip() for k in ("id","tool","source")):
            raise ValueError("missing source provenance")
        raw=item.get("asOf")
        if raw is not None:
            if not isinstance(raw,str) or date.fromisoformat(raw[:10])>date.fromisoformat(cutoff):
                raise ValueError("source after requested cutoff")
        checked.append({"id":item["id"][:80],"tool":item["tool"][:80],
                        "source":item["source"][:250],"as_of":raw})
    if not any(x["as_of"] for x in checked): raise ValueError("no dated sources")
    return {"version":version[:80],"model":model[:120],"answer":answer[:6000],
            "sources":checked,"status":"cli_research_unverified",
            "limitations":"Operator-requested dated research; citations and historical availability not independently verified."}

def run_cli(question,path):
    exe=shutil.which("tradingagents")
    if not exe: raise RuntimeError("Install and configure the official TradingAgents CLI first")
    # Provider configuration remains in the operator's existing CLI environment.
    env=os.environ.copy()
    env["TRADINGAGENTS_SYNC"]="off"
    env["TRADINGAGENTS_NO_UPDATE_CHECK"]="1"
    with open(path,"wb") as out:
        done=subprocess.run([exe,"-p",question,"--json","--limit","question.time=90s",
                             "--limit","question.steps=12"],stdout=out,
                            stderr=subprocess.DEVNULL,env=env,timeout=120,check=False)
    if done.returncode!=0: raise RuntimeError("TradingAgents did not complete successfully")
    if Path(path).stat().st_size>MAX_BYTES: raise ValueError("event file too large")

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--market",choices=sorted(MARKETS),required=True)
    p.add_argument("--symbol",required=True)
    mode=p.add_mutually_exclusive_group(required=True)
    mode.add_argument("--events")
    mode.add_argument("--run",action="store_true",help="Explicitly run configured CLI; may consume provider quota")
    a=p.parse_args()
    if not SYMBOL.fullmatch(a.symbol) or a.symbol in {".",".."}: p.error("invalid symbol")
    root=Path(a.data).resolve(strict=True)
    path=(root/a.market/(a.symbol+".csv")).resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size>20_000_000: p.error("invalid dataset")
    rows=load_bars(path)
    cutoff=rows[-1][0].date().isoformat()
    question=question_for(a.market,a.symbol,cutoff)
    if a.run:
        with TemporaryDirectory() as d:
            events=Path(d)/"events.jsonl"
            run_cli(question,events)
            result=parse_events(events,question,cutoff)
    else:
        result=parse_events(a.events,question,cutoff)
    result["as_of"]=rows[-1][0].isoformat()
    summary="TradingAgents cited research (unverified): "+result["answer"][:390]
    print(write_report(root,a.market,a.symbol,"tradingagents",result,result["version"],
                       "TradingAgents CLI JSONL; operator-configured model",summary))

if __name__=="__main__": main()
