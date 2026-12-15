"""Optional FinRL historical environment diagnostic, with no broker or live execution.
Fixed prior-bar SMA policy; not a trained reinforcement-learning agent.
"""
import argparse
import importlib.metadata
import math
import statistics
from pathlib import Path
from quant_core import MARKETS, load_bars
from prepare_reports import write_report
from report_service import SYMBOL

def policy(closes, index, held):
    """Only earlier completed bars inform a simulated action at the current close."""
    if index < 50: return 0
    history=closes[index-50:index]
    rising=statistics.mean(history[-20:])>statistics.mean(history)
    return 1 if rising and held<1 else -1 if not rising and held>=1 else 0

def metrics(values):
    if len(values)<2 or any(not math.isfinite(v) or v<=0 for v in values):
        raise ValueError("invalid simulated equity history")
    peak=values[0]
    drawdown=0.0
    for v in values:
        peak=max(peak,v)
        drawdown=max(drawdown,1-v/peak)
    return {"paper_return":values[-1]/values[0]-1,"max_drawdown":drawdown,"observations":len(values)}

def offline_environment():
    """Load the installed, pinned historical environment without the eager trade initializer.

    FinRL 0.3.7 imports unrelated live broker modules in its package initializer.
    Use only the installed distribution's fixed historical module, not a remote
    source, mock, broker client or user-selected executable path.
    """
    import importlib.util
    dist = importlib.metadata.distribution("FinRL")
    if dist.version != "0.3.7":
        raise RuntimeError("historical module loader requires FinRL 0.3.7")
    relative = "finrl/meta/env_stock_trading/env_stocktrading.py"
    entry = next((p for p in (dist.files or []) if str(p) == relative), None)
    if entry is None:
        raise RuntimeError("installed FinRL historical environment missing")
    path = Path(dist.locate_file(entry)).resolve(strict=True)
    spec = importlib.util.spec_from_file_location("_quant_finrl_offline_env", path)
    if spec is None or spec.loader is None:
        raise RuntimeError("cannot load installed historical environment")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.StockTradingEnv

def native_replay(rows,symbol,fee_bps=10):
    if not 60<=len(rows)<=100000 or not math.isfinite(fee_bps) or not 0<=fee_bps<=1000:
        raise ValueError("invalid simulation inputs")
    import numpy as np
    import pandas as pd
    StockTradingEnv = offline_environment()
    closes=[r[4] for r in rows]
    # FinRL 0.3.7 uses the first indicator slot as a historical trade-block flag.
    # The synthetic/offline CSV has no halt metadata; this simulation assumes tradable bars.
    frame=pd.DataFrame({"date":[r[0].isoformat() for r in rows],"tic":symbol,
                        "close":closes,"trade_blocked":False})
    initial=max(10000,math.ceil(max(closes)*2)) # simulation normalization, not a recommended capital amount
    cost=fee_bps/10000
    env=StockTradingEnv(df=frame,stock_dim=1,hmax=1,initial_amount=initial,
        num_stock_shares=[0],buy_cost_pct=[cost],sell_cost_pct=[cost],
        reward_scaling=1e-4,state_space=4,action_space=1,tech_indicator_list=["trade_blocked"],
        make_plots=False,print_verbosity=1000000)
    try:
        env.reset()
        if len(env.state)!=4:
            raise RuntimeError("unexpected FinRL state layout")
        for i in range(len(rows)-1):
            if env.day!=i or len(env.state)!=4: raise RuntimeError("unexpected FinRL day or state layout")
            action=policy(closes,i,float(env.state[2]))
            _,_,done,truncated,_=env.step(np.asarray([action],dtype=np.float32))
            if done or truncated: raise RuntimeError("early termination")
        values=[float(v) for v in env.asset_memory]
        if len(values)!=len(rows): raise RuntimeError("equity history mismatch")
        result=metrics(values)
        return {"as_of":rows[-1][0].isoformat(),"status":"native_historical_environment",
                "metrics":result,"simulated_trade_events":int(env.trades),
                "cost_bps_each_side":fee_bps,"policy":"fixed_prior_bar_SMA",
                "trained_agent":False,"live_orders":0,
                "limitations":"One share maximum; historical close execution approximation; final mark-to-market, not liquidation; assumes tradable bars (no halt data); no spread/slippage or calibrated predictive model."}
    finally:
        env.close()

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--market",choices=sorted(MARKETS),required=True)
    p.add_argument("--symbol",required=True)
    p.add_argument("--fee-bps",type=float,default=10)
    a=p.parse_args()
    if not SYMBOL.fullmatch(a.symbol) or a.symbol in {".",".."}: p.error("invalid symbol")
    root=Path(a.data).resolve(strict=True)
    path=(root/a.market/(a.symbol+".csv")).resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size>20_000_000: p.error("invalid dataset")
    result=native_replay(load_bars(path),a.symbol,a.fee_bps)
    m=result["metrics"]
    summary=f"Fixed prior-bar policy in historical FinRL environment: {m['observations']} equity observations; simulated mark-to-market return={m['paper_return']:.6g}, drawdown={m['max_drawdown']:.6g}. Not a trained RL agent or live result."
    print(write_report(root,a.market,a.symbol,"finrl",result,importlib.metadata.version("finrl"),"Local FinRL StockTradingEnv; historical CSV",summary))

if __name__=="__main__": main()
