"""Optional native adapters and report ingestion. Importability is not connectivity."""
import importlib.util
import shutil
import json
import math
from pathlib import Path
from quant_core import ENGINES, utc

MODULES = {"qlib":"qlib","rd-agent":"rdagent","chronos":"chronos",
           "tradingagents":"tradingagents","nautilustrader":"nautilus_trader",
           "finrl":"finrl","cryptofeed":"cryptofeed","openalgo":"openalgo"}

def inventory():
    result = {}
    for name, module in MODULES.items():
        try: available = bool(shutil.which("tradingagents")) if name == "tradingagents" else importlib.util.find_spec(module) is not None
        except (ImportError, ValueError): available = False
        result[name] = {"package_present":available,"status":"not_connected"}
    return result

def chronos_forecast(rows, model_dir):
    """Explicit local model directory; never downloads weights or enables remote code."""
    from chronos import BaseChronosPipeline
    import torch
    path = Path(model_dir).resolve(strict=True)
    if not path.is_dir(): raise ValueError("local model directory required")
    pipeline = BaseChronosPipeline.from_pretrained(str(path), device_map="cpu", local_files_only=True, trust_remote_code=False)
    q, _ = pipeline.predict_quantiles(torch.tensor([r[4] for r in rows], dtype=torch.float32),
                                      prediction_length=1, quantile_levels=[.1,.5,.9])
    values = q.detach().cpu().reshape(-1).tolist()
    if len(values)!=3 or not all(math.isfinite(x) for x in values) or values!=sorted(values):
        raise ValueError("invalid quantiles")
    return {"engine":"chronos","status":"local_inference","as_of":rows[-1][0].isoformat(),
            "q10":values[0],"q50":values[1],"q90":values[2],"horizon_bars":1,
            "calibrated":False}

def qlib_history(provider_dir, instrument, start, end):
    """Read configured local Qlib dataset, not a trained Qlib prediction."""
    import qlib
    from qlib.data import D
    path = Path(provider_dir).resolve(strict=True)
    if not path.is_dir(): raise ValueError("local provider directory required")
    qlib.init(provider_uri=str(path))
    data = D.features([instrument], ["$open","$high","$low","$close","$volume"],
                      start_time=start,end_time=end,freq="day")
    return {"engine":"qlib","status":"local_data_read","rows":int(len(data)),
            "instrument":instrument,"start":start,"end":end,"prediction":None}

def read_report(path, engine, market, symbol, as_of):
    """Import reviewed external engine output as evidence, not as executed engine."""
    if engine not in ENGINES: raise ValueError("unknown engine")
    p = Path(path)
    if p.stat().st_size > 64000: raise ValueError("report too large")
    data = json.loads(p.read_text(encoding="utf-8"))
    if data.get("engine") != engine or data.get("market") != market or data.get("symbol") != symbol:
        raise ValueError("identity mismatch")
    if utc(data["as_of"]) > utc(as_of): raise ValueError("future evidence")
    for key in ("version","source","summary"):
        if not isinstance(data.get(key),str) or not data[key].strip(): raise ValueError("missing provenance")
    return {"engine":engine,"status":"imported_unverified","as_of":data["as_of"],
            "version":data["version"][:80],"source":data["source"][:250],"summary":data["summary"][:500]}
