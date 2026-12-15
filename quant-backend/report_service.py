"""Local-only authenticated historical report service. No broker or order endpoints.
Put an authenticated TLS reverse proxy in front before any remote deployment.
"""
import argparse
import hmac
import json
import os
import re
from pathlib import Path
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlsplit, parse_qs
from quant_core import MARKETS, load_bars, indicators, replay
from engine_bridge import inventory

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
    return {"schema":1,"status":"historical_research","market":market,"symbol":symbol,
            "metrics":indicators(rows),"paper_benchmark":replay(rows),
            "engines":inventory(),"evidence":[],"orders_enabled":False}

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
            if target.path != "/v1/analyze":
                self.reply(404,{"status":"not_found"}); return
            try:
                params = parse_qs(target.query, strict_parsing=True, max_num_fields=2)
                if set(params)!={"market","symbol"} or any(len(v)!=1 for v in params.values()):
                    raise ValueError("invalid parameters")
                data = report_for(root,params["market"][0],params["symbol"][0])
            except (OSError, ValueError, KeyError):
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
