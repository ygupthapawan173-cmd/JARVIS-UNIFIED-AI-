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
No server deployed; no Android network bridge. Do not expose files/engine outputs as a public unauthenticated service.
No production readiness claim; upstream license/dependency pinning, native engine runs, data entitlements, calibration,
market session validation, server authentication, Android wiring and physical testing remain required.
