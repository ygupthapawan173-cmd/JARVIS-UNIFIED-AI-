"""Operator-invoked check of the configured QUANT HTTPS report origin.

No credentials in arguments or output; no redirects, orders or provider calls.
A successful check proves report transport only, not a live feed.
"""
import argparse
import json
import math
import os
import ssl
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, HTTPSHandler, Request, build_opener

from quant_core import ENGINES, MARKETS
from report_service import SYMBOL

class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None

def validate_origin(value):
    parsed = urlsplit(value)
    if (parsed.scheme != "https" or not parsed.hostname or parsed.username is not None
            or parsed.password is not None or parsed.path not in ("", "/")
            or parsed.query or parsed.fragment or any(c.isspace() for c in value)):
        raise ValueError("an HTTPS origin without credentials or path is required")
    if parsed.port is not None and not 1 <= parsed.port <= 65535:
        raise ValueError("invalid port")
    return value.rstrip("/")

def verify(origin, token, market, symbol, fetch=None):
    origin = validate_origin(origin)
    if len(token) < 24 or any(c in token for c in "\r\n"):
        raise ValueError("a private report token is required")
    if market not in MARKETS or not SYMBOL.fullmatch(symbol) or symbol in {".", ".."}:
        raise ValueError("invalid instrument")
    if fetch is None:
        context = ssl.create_default_context()
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        opener = build_opener(NoRedirect(), HTTPSHandler(context=context))
        def fetch(path, authorized):
            headers = {"Authorization": "Bearer " + token} if authorized else {}
            try:
                with opener.open(Request(origin+path, headers=headers), timeout=10) as response:
                    data = response.read(1_000_001)
                    if len(data)>1_000_000:
                        raise ValueError("oversized response")
                    return response.status, json.loads(data)
            except HTTPError as exc:
                return exc.code, {}
    result = {"schema":1, "market":market, "symbol":symbol,
              "authentication_verified":False, "health_verified":False,
              "history_verified":False, "quote_status":"not_checked",
              "live_feed_verified":False, "orders_enabled":False}
    if fetch("/v1/health", False)[0] != 401:
        raise ValueError("expected authentication")
    status, health = fetch("/v1/health", True)
    if (status != 200 or health.get("schema") != 1 or
            health.get("status") != "historical_only" or
            health.get("orders_enabled") is not False or
            set(health.get("engines", {})) != set(ENGINES)):
        raise ValueError("incompatible health response")
    result["authentication_verified"] = result["health_verified"] = True
    query = "?" + urlencode({"market":market,"symbol":symbol})
    status, report = fetch("/v1/analyze"+query, True)
    if status == 200:
        if (report.get("schema") != 1 or report.get("market") != market or
                report.get("symbol") != symbol or report.get("orders_enabled") is not False or
                report.get("status") != "historical_research"):
            raise ValueError("incompatible report")
        close = report["metrics"]["last_close"]
        if type(close) not in (int,float) or not math.isfinite(close) or close <= 0:
            raise ValueError("invalid historical price")
        result["history_verified"] = True
        result["historical_as_of"] = report["metrics"]["as_of"]
    elif status != 422:
        raise ValueError("unexpected historical response")
    if market == "CRYPTO":
        result["quote_status"] = "not_supported"
    else:
        status, quote = fetch("/v1/quote"+query, True)
        if status == 200:
            if (quote.get("schema") != 1 or quote.get("status") != "snapshot" or
                    quote.get("market") != market or quote.get("symbol") != symbol or
                    quote.get("orders_enabled") is not False or quote.get("currency") != "INR" or
                    type(quote.get("delayed")) is not bool):
                raise ValueError("incompatible quote")
            price = quote.get("price")
            if type(price) not in (int,float) or not math.isfinite(price) or price <= 0:
                raise ValueError("invalid quote price")
            result["quote_status"] = "delayed_snapshot" if quote["delayed"] else "provider_claimed_current_snapshot"
        elif status == 422:
            result["quote_status"] = "missing_or_invalid"
        else:
            raise ValueError("unexpected quote response")
    return result

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--origin", required=True)
    p.add_argument("--market", choices=sorted(MARKETS), required=True)
    p.add_argument("--symbol", required=True)
    a = p.parse_args()
    try:
        result = verify(a.origin, os.environ.get("QUANT_REPORT_TOKEN",""), a.market, a.symbol)
    except (ValueError, TypeError, KeyError, AttributeError, OSError, URLError, OverflowError, RecursionError):
        p.exit(2, "Deployment verification failed: check trusted HTTPS, authentication and report schema.\n")
    print(json.dumps(result, indent=2, allow_nan=False))
    return 0 if result["history_verified"] and result["quote_status"] != "missing_or_invalid" else 1

if __name__ == "__main__":
    raise SystemExit(main())
