# QUANT OMEGA X — final verification

Previous stable APK: [8.0.82](https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases/tag/v8.0.82).
The signed release and Android API 34 x86_64 ONNX instrumentation passed.
8.0.83 removes credential-based Quant runtime routes.

## Keyless data policy (8.0.83)
Crypto uses the existing public Binance market-data route. NSE/BSE, NIFTY50, BANKNIFTY and NFT use authorized historical CSV imports. No automatic public stock/NFT feed was verified or added in this patch. No data keys, server configuration, or credential requests in Quant. Existing legacy Quant preferences are cleared when the terminal is opened or research is requested. Do not confuse historical imports with live quotes. Physical verification and new release CI remain pending.

## Physical Android 16 test (owner action)
Install signed 8.0.82 as an update; check package and data continuity. In Jarvis Pro, explicitly open the terminal using voice, analyze BTCUSDT history, check forecast gate and source, start/stop public stream, leave screen to confirm cancellation, try authorized stock/NFT CSV imports, switch persona to confirm access gating, and test lock-screen/background voice behavior independently. Record device model, APK version, pass/fail and actual error messages. Emulator success is not a physical device test.

## Prospective evidence
Run 49551290474 scored three observations; BTC and ETH baseline error was lower, SOL raw model error was lower. Not generalized skill. Scheduled capture four times daily, later scoring four times daily and a daily summary deduplicating target windows are configured in GitHub Actions. Scheduled runs require GitHub Actions enabled and successful network access; delays or missing/late artifacts must fail rather than invent scores. Summary uses the most recent 30 successful scoring runs (not a lifetime archive), reports per-symbol counts and MAE, and never asserts generalized accuracy. No orders. No accuracy guarantee.

## 8.0.84 candidate
Public Magic Eden Solana collection stats route (explicit request only, no credentials); fixed endpoint, exact symbol, numeric lamport floor conversion, no claim of timestamp freshness or trading access. The API is subject to change; CI must verify the actual response before connectivity is claimed. https://docs.magiceden.io/reference/get_collections-symbol-stats and https://docs.magiceden.io/reference/solana-api-keys. NSE's official keyless MCP is informational and non-commercial, not for trading or model training; no NSE automated scraping or model fitting on MCP data has been added. NSE/BSE/index historical import remains. https://www.nseindia.in/nse-mcp . Previous 8.0.83 signed APK and four emulator tests passed. New release verification pending.

## 8.0.85 stable and final integration checks
APK #124 and native Android workflow #8 passed; signed publication and continuity passed. Added synthetic instrumented tests for NSE index/BSE stock CSV import, retrieval through the same research evidence function used by voice tools, missing data diagnostics and persona restrictions. The new tests require six successful instrumented test cases in CI. This is test-only; no APK version increment or live exchange permission, microphone test, or physical device result is implied. Stable signed APK: https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases/tag/v8.0.85 .

## 8.0.86 candidate — official NSE informational view
Added an explicit terminal control for personal informational NSE stock/NIFTY 50/NIFTY BANK snapshots via official CM MCP. Source: https://www.nseindia.in/nse-mcp . Fixed HTTPS endpoint, MCP initialization, schema discovery, two allowlisted read tools, bounded responses and cancellable requests. Intraday snapshots are described by NSE as approximately 1–3 minutes delayed, not tick-by-tick and may be older. Provider response is displayed verbatim as unverified informational content, not fed to voice model, forecasting, journal, alerts, training or trading. No market data key, account, private server or data retention. No BSE live support. CI checks actual requests without logging or archiving market data; endpoint result and signed APK remain pending until CI passes. Prior 8.0.85 remains stable.
