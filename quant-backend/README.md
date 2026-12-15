# QUANT OMEGA X offline research core

Python 3.11+; standard-library core. Run `python -m unittest -v` in this directory.
Supply authorized, timezone-aware **closed** OHLCV CSV with header
`timestamp,open,high,low,close,volume`. Run
`python run_research.py --csv bars.csv --market NSE --symbol RELIANCE`.
The fixed historical benchmark is not NautilusTrader or FinRL and is not a live recommendation.
Chronos optional local model inference via `--chronos-model PATH` (requires compatible chronos-forecasting and torch).
Qlib optional local data read via `--qlib-provider PATH` (requires compatible pyqlib and dataset).
Both optional adapters require independent version/weight/data provisioning and real tests.
Other engines (RD-Agent, TradingAgents, NautilusTrader, FinRL, Cryptofeed, OpenAlgo)
can contribute reviewed JSON evidence via `--report engine=FILE`: fields engine, market, symbol, as_of (UTC ISO), version, source, summary.
This is a report interchange, not execution of those engines. No automatic execution or installation.
OpenAlgo may require market-data credentials; no broker trading credentials are requested here.
No public server deployed; Android has a configurable HTTPS report client. Do not expose files/engine outputs as a public unauthenticated service.
No production readiness claim; upstream license/dependency pinning, native engine runs, data entitlements, calibration,
market session validation, server authentication, Android wiring and physical testing remain required.

## Local report service
`QUANT_REPORT_TOKEN` must contain a private service token of at least 24 characters (not a broker key). Run `python report_service.py --data /path/to/authorized-data` on a workstation. Files are grouped by market (`NSE/RELIANCE.csv`, etc.). The service binds localhost only and serves authenticated historical `/v1/health` and `/v1/analyze?market=NSE&symbol=RELIANCE` GETs. No orders or live data. For remote use, configure a TLS reverse proxy and access policy; none is deployed. Android supports file import and an explicitly configured HTTPS report connection.

## Android connectivity
Sovereign Terminal > Backend settings accepts a user-configured HTTPS origin and a private report service token; use a TLS reverse proxy for the local-only service. `/v1/quote` reads authorized provider JSON at `quotes/NSE/SYMBOL.json` or `quotes/BSE/SYMBOL.json` with market, symbol, currency=INR, price, timezone-aware as_of, source and boolean delayed. Supply these files from a licensed data provider; no live feed or provider credentials are bundled. `/v1/analyze` also reads validated external engine reports at `reports/ENGINE/MARKET/SYMBOL.json`. These remain imported, unverified evidence. No engine is installed or deployed by this source change. Background alerts are opt-in OS-scheduled snapshots, 15+ minutes, not real-time.

## Deployment preparation and native reports
Linux workstation/server only: set `QUANT_REPORT_TOKEN` privately and `QUANT_DATA_DIR` to an authorized data folder readable by UID 65534, then run `docker compose up --build -d` in this directory. Service remains bound to localhost via Linux host networking; configure a trusted HTTPS reverse proxy separately. The container intentionally excludes heavy native engines. No hosting is provisioned by this commit.

After independently installing compatible audited packages, providing model weights and local Qlib data, run `python prepare_reports.py --data /path/to/data --market CRYPTO --symbol BTCUSDT --chronos-model /path/to/local/model` (or `--qlib-provider /path/to/qlib-data`). It writes validated reports atomically to the existing server report paths. Server reads them via `/v1/analyze`; Android displays provenance and unverified report summary. This is operator-run precomputation, not live execution in HTTP requests. Test fixtures validate transport, not model accuracy. Qlib is data-only, Chronos quantiles are uncalibrated. Six other engines still need independently generated reviewed reports and native runtime integration. No brokerage keys or orders.

Upstream API references: https://github.com/amazon-science/chronos-forecasting/blob/main/src/chronos/base.py and https://github.com/microsoft/qlib/blob/main/docs/start/getdata.rst.

## Public crypto data collection
Run `python public_history.py --data /path/to/data --symbol BTCUSDT --interval 1h --limit 300` for a one-shot public spot OHLCV import. It validates consecutive closed candles and refuses to overwrite an existing dataset. This provides real historical data when the public endpoint is reachable, without a trading key. Rate limits and regional access apply. Public BTCUSDT closed-bar import and analysis passed in CI run 49495346339.

Optional native Cryptofeed adapter: after installing a compatible audited Cryptofeed version in its own environment, run `python cryptofeed_capture.py --symbol BTC-USDT --interval 1h --output new-capture.csv`. The public Binance candle callback writes only closed, valid increasing observations to a new file. Stop explicitly, validate continuity and provenance, then import into the authorized research data directory. No private channels, order routing or automated trading. Upstream callback API: https://github.com/bmoscon/cryptofeed . Actual package installation, network/runtime execution and dataset reconciliation remain unverified. This collector is not a deployed streaming backend.

## NautilusTrader offline observation replay
Optional Python 3.12+ environment with compatible NautilusTrader and pandas: import ETHUSDT closed bars using public_history.py, then run `python nautilus_replay.py --data /path/to/data --interval 1h`. The native BacktestEngine replays bars through an observer strategy on an ETHUSDT test instrument, checks count, scores fixed historical SMA direction against the next close, and publishes a reviewed-format report. No order submission, fills or execution clients. The native adapter is limited to ETHUSDT; this is not a full trading simulation. Upstream reference: https://nautilustrader.io/docs/latest/getting_started/quickstart/ . Native observer replay passed with synthetic bars in CI run 49492265054; target deployment and actual-market replay remain unverified.

## FinRL historical environment adapter
In an isolated, compatible, independently audited FinRL environment, run `python finrl_replay.py --data /path/to/data --market NSE --symbol RELIANCE`. Uses the native `StockTradingEnv` with one asset, prior-bar SMA decisions, fixed one-share maximum, configured simulation fees, and a chronological historical CSV. Publishes a report with simulated mark-to-market return and drawdown; no trained policy, broker connection or live orders. Native environment execution is not exercised by standard-library CI; tests cover deterministic policy/metrics. Upstream API: https://github.com/AI4Finance-Foundation/FinRL/blob/master/finrl/meta/env_stock_trading/env_stocktrading.py . FinRL 0.3.7 native historical simulation passed in CI run 49494222798; actual-market validation remains open. The offline loader uses the installed historical module without importing broker clients and assumes tradable bars where halt metadata is absent.

## RD-Agent reviewed factor adapter
Install a compatible audited RD-Agent package in a separate environment. Provide a reviewed JSON definition with name, description, formulation and variables (string-to-string description map); provide a CSV with timestamp, available_at and value. Run `python rdagent_review.py --data /path/to/data --market NSE --symbol RELIANCE --definition factor.json --factor-values factor.csv`. The native FactorTask metadata interface is used, and deterministic historical alignment/correlation is computed separately. Formula text is not executed. Availability/provenance are supplied by the operator; no claim of out-of-sample accuracy. Native FactorTask metadata and historical alignment passed in CI run 49494495038; model inference is not tested. The autonomous RD loop, generated code execution, model provider and experiment deployment are not integrated. Upstream FactorTask source: https://github.com/microsoft/RD-Agent/blob/main/rdagent/components/coder/factor_coder/factor.py .

## TradingAgents CLI research adapter
Current upstream uses Node.js 22+ and the documented `tradingagents -p ... --json` interface, not the earlier Python graph. Install and configure a compatible audited CLI separately with your existing supported model provider or local model server. `python tradingagents_review.py --data /path/to/data --market NSE --symbol RELIANCE --run` explicitly starts bounded research (may consume model/data quota); `--events FILE` imports a matching single-turn JSONL export instead. Sync and update checks are disabled for the launched process. No credentials are copied into this repo. Dated citations later than the dataset cutoff, incomplete turns and mismatched requests are rejected; results remain unverified, not point-in-time proof. CLI installation and option compatibility passed in CI run 49494877967; model execution and data access remain untested. JSONL interchange uses synthetic events. See https://github.com/TauricResearch/TradingAgents/blob/main/docs/usage.md and https://github.com/TauricResearch/TradingAgents/blob/main/src/contracts/events.ts .

## OpenAlgo authorized export adapter
The upstream market-data API requires an OpenAlgo app key and may depend on broker access. To preserve the no-broker-key design, this adapter only imports authorized JSON response exports, never calls OpenAlgo directly. Run `python openalgo_import.py --data /path/to/data --market NSE --symbol RELIANCE --export history.json --history-open-minutes 5` only when the operator confirms timestamps are bar opens and symbol/exchange are correct. Supports intraday closed bars only. For a quote export, use `--quote-observed-at` with the true timezone-aware observation timestamp; output is always delayed/unverified, so it cannot trigger live threshold alerts. Both modes refuse overwrite. Upstream references: https://github.com/marketcalls/openalgo/blob/main/docs/api/market-data/history.md and https://github.com/marketcalls/openalgo/blob/main/docs/api/market-data/quotes.md . Export CLI-to-report integration passed in CI run 49495085931 with synthetic NSE/BSE inputs; direct market feed and actual provider runtime are not connected. No API credentials are stored or required by this adapter.

## Verified deployment baseline (2026-12-15)

The report container, local TLS proxy, production Caddy configuration and Compose
runtime passed CI. This is not a publicly hosted service.

- Native adapter smoke coverage: NautilusTrader observer, Cryptofeed candle objects,
  Qlib local binary data, Chronos local model, FinRL historical environment, RD-Agent
  FactorTask metadata; TradingAgents CLI compatibility and OpenAlgo export interchange.
- Chronos real BTCUSDT one-hour retrospective evaluation (run 49495504576):
  24 predictions, direction accuracy 62.5%, MAE 250.42 USDT versus persistence
  263.04 USDT, Q10–Q90 empirical coverage 87.5%. Small single-asset sample,
  not a prospective or profitability claim.
- Production runtime CI run 49496342442: local certificate-validated HTTPS,
  token authentication, read-only report routes. No public DNS or ACME certificate
  issuance was tested.

## Production operator runbook

Requires a Linux host with Docker Engine and Compose v2, an owned DNS hostname
pointing to that host, and authorized data. Configure the firewall to permit
HTTPS and HTTP for Caddy certificate issuance/redirects; do not expose port 8765.
Do not deploy on a shared untrusted host: both containers use host networking.
Review dependencies and data-provider terms before exposing the service.

From a trusted checkout of the tested revision, in `quant-backend`:

```bash
export QUANT_DOMAIN=quant.your-domain.example
export QUANT_DATA_DIR=/absolute/path/to/authorized-data
umask 077
# Generate once, then retain privately in a password manager or host secret store.
# For subsequent restarts reuse the existing secret rather than generating a new one.
export QUANT_REPORT_TOKEN="$(openssl rand -hex 32)"
docker compose -f compose.yaml -f compose.production.yaml config --quiet
docker compose -f compose.yaml -f compose.production.yaml up --build -d
docker compose -f compose.yaml -f compose.production.yaml ps
```

Replace the example domain and data directory with real values. The directory
must be traversable/readable by UID 65534. Keep the service token out of source
control, logs, shared screenshots and chat. Docker administrators can access
container environment variables. Use trusted host administration and protect
the Caddy certificate data volume. Do not delete that volume during ordinary updates.

Once public certificate issuance succeeds, verify from a trusted client:

```bash
# Uses normal certificate and hostname verification. No insecure TLS options.
python - <<'PY'
import json, os
from urllib.request import Request, urlopen
from urllib.error import HTTPError
base = "https://" + os.environ["QUANT_DOMAIN"]
try:
    urlopen(base + "/v1/health", timeout=10).close()
except HTTPError as e:
    assert e.code == 401
else:
    raise RuntimeError("Expected token authentication")
request = Request(base + "/v1/health", headers={
    "Authorization": "Bearer " + os.environ["QUANT_REPORT_TOKEN"]})
with urlopen(request, timeout=10) as response:
    result = json.load(response)
assert result["orders_enabled"] is False
assert len(result["engines"]) == 8
print("Authenticated HTTPS health check passed.")
PY
```

For Android, enter the actual HTTPS origin (no path or query) and same private
report token in Sovereign Terminal > Backend settings. Test health, an instrument
with authorized historical data, and an authorized quote snapshot separately.
A health success does not establish live feed connectivity. Verify on the actual
phone, including network changes and expired/missing datasets. Do not label
delayed or historical evidence as live.

Stop services with `docker compose -f compose.yaml -f compose.production.yaml down`
(without `-v`). Before upgrading, retain the prior tested source revision and data
backup. Roll back by redeploying the prior revision with the same secret and volumes.

Remaining external dependencies: actual server and DNS, provider entitlement
and current NSE/BSE data, target-host installation of optional native engines,
larger prospective validation, and physical Android testing. No broker orders,
credentials or automatic trades are part of the report backend.
