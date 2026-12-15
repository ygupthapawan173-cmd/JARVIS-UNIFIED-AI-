"""Optional native NautilusTrader historical bar replay.

Deliberately no order submission, execution clients, live nodes or broker keys.
Uses a fixed ETH/USDT test instrument for replay diagnostics; this is not a
venue-accurate fill simulation. Python 3.12+ and compatible NautilusTrader
installation are operator prerequisites.
"""
import argparse
import importlib.metadata
import statistics
from pathlib import Path
from quant_core import load_bars
from prepare_reports import write_report

INTERVALS = {"15m": ("15-MINUTE",900), "1h": ("1-HOUR",3600), "1d": ("1-DAY",86400)}

def validate_interval(rows, interval):
    if interval not in INTERVALS or len(rows)<60:
        raise ValueError("need at least 60 closed bars at a supported interval")
    seconds=INTERVALS[interval][1]
    if any((b[0]-a[0]).total_seconds()!=seconds for a,b in zip(rows,rows[1:])):
        raise ValueError("non-contiguous bar interval")

def score_observations(values):
    """Direction check: signal uses the observed close, outcome is the next close."""
    correct=count=0
    for i in range(49,len(values)-1):
        window=values[:i+1]
        fast=statistics.mean(window[-20:])
        slow=statistics.mean(window[-50:])
        direction=(fast>slow)-(fast<slow)
        actual=(values[i+1]>values[i])-(values[i+1]<values[i])
        if direction:
            count+=1
            correct+=int(direction==actual)
    return {"observations":count,"direction_accuracy":correct/count if count else None}

def native_replay(rows, interval):
    validate_interval(rows,interval)
    import pandas as pd
    from nautilus_trader.backtest.engine import BacktestEngine
    from nautilus_trader.config import BacktestEngineConfig, LoggingConfig, StrategyConfig
    from nautilus_trader.model.data import BarType
    from nautilus_trader.model.enums import AccountType, OmsType
    from nautilus_trader.model.currencies import USDT
    from nautilus_trader.model.objects import Money
    from nautilus_trader.persistence.wranglers import BarDataWrangler
    from nautilus_trader.trading.strategy import Strategy
    try:
        from nautilus_trader.test_kit.providers import TestInstrumentProvider
    except ImportError:
        from nautilus_trader.testkit.providers import TestInstrumentProvider

    instrument=TestInstrumentProvider.ethusdt_binance()
    bar_type=BarType.from_str(f"{instrument.id}-{INTERVALS[interval][0]}-LAST-EXTERNAL")
    frame=pd.DataFrame([r[1:] for r in rows],
        columns=["open","high","low","close","volume"], index=pd.DatetimeIndex([r[0] for r in rows]))
    bars=BarDataWrangler(bar_type,instrument).process(frame)

    class ObserverConfig(StrategyConfig, frozen=True):
        bar_type: BarType

    class Observer(Strategy):
        def __init__(self,config):
            super().__init__(config)
            self.observed=[]
        def on_start(self):
            self.subscribe_bars(self.config.bar_type)
        def on_bar(self,bar):
            self.observed.append(float(bar.close))

    observer=Observer(ObserverConfig(bar_type=bar_type))
    engine=BacktestEngine(config=BacktestEngineConfig(logging=LoggingConfig(log_level="ERROR")))
    try:
        engine.add_venue(venue=instrument.id.venue,oms_type=OmsType.NETTING,
            account_type=AccountType.CASH,starting_balances=[Money(10000,USDT)])
        engine.add_instrument(instrument)
        engine.add_data(bars)
        engine.add_strategy(observer)
        engine.run()
        if len(observer.observed)!=len(rows): raise RuntimeError("bar replay count mismatch")
        return {"as_of":rows[-1][0].isoformat(),"status":"native_observation_replay",
                "bars":len(observer.observed),"metrics":score_observations(observer.observed),
                "orders_submitted":0,"instrument":"ETHUSDT test instrument"}
    finally:
        engine.dispose()

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--interval",choices=sorted(INTERVALS),default="1h")
    a=p.parse_args()
    root=Path(a.data).resolve(strict=True)
    path=(root/"CRYPTO"/"ETHUSDT.csv").resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size>20_000_000: p.error("invalid dataset")
    result=native_replay(load_bars(path),a.interval)
    metrics=result["metrics"]
    summary=f"Native historical observation replay: {result['bars']} bars, {metrics['observations']} next-close direction observations. Accuracy={metrics['direction_accuracy']}. No simulated fills or live orders."
    print(write_report(root,"CRYPTO","ETHUSDT","nautilustrader",result,
        importlib.metadata.version("nautilus_trader"),"Local NautilusTrader bar replay; ETHUSDT test instrument",summary))

if __name__=="__main__": main()
