"""Local-only authenticated historical report service. No broker or order endpoints.
Put an authenticated TLS reverse proxy in front before any remote deployment.
"""
import argparse
import hmac
import json
import math
from datetime import datetime, timezone
import os
import re
from pathlib import Path
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlsplit, parse_qs
from quant_core import MARKETS, ENGINES, load_bars, indicators, replay, utc
from engine_bridge import inventory, read_report

SYMBOL = re.compile(r"[A-Z0-9._&-]{1,24}\Z")

def report_for(root, market, symbol):
    if market not in MARKETS or not SYMBOL.fullmatch(symbol) or symbol in {".",".."}:
        raise ValueError("invalid market or symbol")
    # Filename is a single validated component, never arbitrary paths.
    folder = Path(root).resolve(strict=True)
    path = (folder / market / (symbol + ".csv")).resolve(strict=True)
    if not path.is_relative_to(folder) or not path.is_file() or path.stat().st_size > 20_000_000:
        raise ValueError("invalid dataset")
    rows = load_bars(path)
    evidence = []
    for engine in ENGINES:
        candidate = (folder / "reports" / engine / market / (symbol + ".json")).resolve()
        if candidate.is_relative_to(folder) and candidate.is_file():
            try: evidence.append(read_report(candidate,engine,market,symbol,rows[-1][0].isoformat()))
            except (OSError, ValueError, KeyError, TypeError, AttributeError, OverflowError, RecursionError):
                # A corrupt optional report must not suppress valid research data.
                continue
    return {"schema":1,"status":"historical_research","market":market,"symbol":symbol,
            "metrics":indicators(rows),"paper_benchmark":replay(rows),
            "engines":inventory(),"evidence":evidence,"orders_enabled":False}

def quote_for(root, market, symbol):
    """Authorized provider snapshot interchange; never scrape a broker or invent live data."""
    if market not in {"NSE","BSE"} or not SYMBOL.fullmatch(symbol) or symbol in {".",".."}:
        raise ValueError("invalid instrument")
    folder=Path(root).resolve(strict=True)
    path=(folder/"quotes"/market/(symbol+".json")).resolve(strict=True)
    if not path.is_relative_to(folder) or not path.is_file() or path.stat().st_size>16000:
        raise ValueError("invalid quote")
    obj=json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(obj, dict):
        raise ValueError("quote must be a JSON object")
    if obj.get("market")!=market or obj.get("symbol")!=symbol or obj.get("currency")!="INR" or type(obj.get("delayed")) is not bool:
        raise ValueError("invalid quote metadata")
    if type(obj.get("price")) not in (int, float) or not isinstance(obj.get("as_of"), str):
        raise ValueError("invalid quote field types")
    price=float(obj["price"])
    at=utc(obj["as_of"])
    source=obj.get("source")
    if not math.isfinite(price) or price<=0 or at>datetime.now(timezone.utc) or not isinstance(source,str) or not source.strip():
        raise ValueError("invalid quote")
    return {"schema":1,"status":"snapshot","market":market,"symbol":symbol,"currency":"INR",
            "price":price,"quote_at_ms":int(at.timestamp()*1000),"source":source[:120],"delayed":obj["delayed"],"orders_enabled":False}

def handler(root, token):
    if len(token) < 24:
        raise ValueError("a long private service token is required")
    class Reports(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass
        def reply(self, code, payload):
            data = json.dumps(payload, allow_nan=False, separators=(",",":")).encode()
            self.send_response(code)
            self.send_header("Content-Type","application/json")
            self.send_header("Cache-Control","no-store")
            self.send_header("Content-Length",str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        def do_GET(self):
            supplied = self.headers.get("Authorization","")
            if not hmac.compare_digest(supplied.encode("utf-8"), ("Bearer "+token).encode("utf-8")):
                self.reply(401,{"status":"unauthorized"}); return
            target = urlsplit(self.path)
            if target.path == "/v1/health":
                self.reply(200,{"schema":1,"status":"historical_only","orders_enabled":False,"engines":inventory()}); return
            if target.path not in {"/v1/analyze","/v1/quote"}:
                self.reply(404,{"status":"not_found"}); return
            try:
                params = parse_qs(target.query, strict_parsing=True, max_num_fields=2)
                if set(params)!={"market","symbol"} or any(len(v)!=1 for v in params.values()):
                    raise ValueError("invalid parameters")
                data = (quote_for if target.path == "/v1/quote" else report_for)(root,params["market"][0],params["symbol"][0])
                # Reject non-finite derived metrics before sending any response headers.
                json.dumps(data, allow_nan=False)
            except (OSError, ValueError, KeyError, TypeError, AttributeError, OverflowError, RecursionError):
                self.reply(422,{"status":"unavailable","message":"No valid authorized historical dataset."}); return
            self.reply(200,data)
    return Reports

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--data",required=True)
    p.add_argument("--port",type=int,default=8765)
    a = p.parse_args()
    root = Path(a.data).resolve(strict=True)
    server = HTTPServer(("127.0.0.1",a.port),handler(root,os.environ.get("QUANT_REPORT_TOKEN","")))
    server.serve_forever()

if __name__ == "__main__": main()
