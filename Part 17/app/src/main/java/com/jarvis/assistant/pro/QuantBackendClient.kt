package com.jarvis.assistant.pro

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only fixed API paths, no redirects, no broker credentials or model-generated host. */
object QuantBackendClient {
    data class Config(val url: HttpUrl, val token: String)
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).build()
    private fun prefs(c: Context) = EncryptedSharedPreferences.create(c.applicationContext,
        "quant_service_config",
        MasterKey.Builder(c.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    internal fun endpoint(raw: String): HttpUrl? {
        val u = raw.trim().toHttpUrlOrNull() ?: return null
        return u.takeIf { it.scheme == "https" && it.username.isEmpty() && it.password.isEmpty() &&
            it.query == null && it.fragment == null && it.encodedPath == "/" }
    }
    fun config(context: Context): Config? = runCatching {
        val p = prefs(context)
        val url = endpoint(p.getString("url", "").orEmpty()) ?: return null
        val token = p.getString("token", "").orEmpty()
        if (token.length !in 24..512 || token.any { it.code !in 33..126 }) null else Config(url, token)
    }.getOrNull()
    fun save(context: Context, raw: String, token: String): Boolean {
        if (!QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID)) return false
        val u = endpoint(raw) ?: return false
        if (token.length !in 24..512 || token.any { it.code !in 33..126 }) return false
        return runCatching {
            prefs(context).edit().putString("url",u.toString()).putString("token",token).commit()
        }.getOrDefault(false)
    }
    fun clear(context: Context) { runCatching { prefs(context).edit().clear().commit() } }

    private class HttpFailure(val code:Int): IOException("HTTP " + code)
    private suspend fun requestText(request: Request, maxBytes: Long = 64_000L): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) throw HttpFailure(it.code)
                        val body = it.body ?: throw IOException("Empty response")
                        if (body.source().request(maxBytes + 1)) throw IOException("Response too large")
                        body.string()
                    }
                    if (cont.isActive) cont.resume(value)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }
    private suspend fun request(request: Request): JSONObject = JSONObject(requestText(request))
    private suspend fun nativeAnalysis(c: Context, symbol: String): JSONObject? {
        if (!Regex("[A-Z0-9]{1,24}").matches(symbol)) return null
        return try {
            val url = "https://data-api.binance.vision/api/v3/klines".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("symbol",symbol).addQueryParameter("interval","1h")
                .addQueryParameter("limit","300").build()
            val raw = requestText(Request.Builder().url(url).get().build(), 256_000L)
            val capturedAt = System.currentTimeMillis()
            val report = withContext(Dispatchers.Default) {
                QuantNativeCore.report(symbol,QuantNativeCore.parse(raw,"1h",capturedAt),"1h",QuantOnnxScorer::score)
            }
            val saved = QuantJournal.acceptNativeReport(c,report)
            if (saved) withContext(Dispatchers.IO) { QuantJournal.cacheHistory(c,symbol,raw,capturedAt) }
            if (saved) researchEvidence(report,"native_binance_1h") else null
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    private suspend fun cachedAnalysis(c: Context, symbol: String): JSONObject? = try {
        val cached = withContext(Dispatchers.IO) { QuantJournal.cachedHistory(c,symbol) }
        if (cached == null) null else {
            val report = withContext(Dispatchers.Default) {
                QuantNativeCore.report(symbol,QuantNativeCore.parse(cached.first,"1h",cached.second),"1h",QuantOnnxScorer::score)
            }
            if (QuantJournal.acceptNativeReport(c,report,cached=true)) researchEvidence(report,"cached_native_binance_1h") else null
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    private suspend fun backend(c: Context, route: String, market: String? = null, symbol: String? = null): JSONObject? {
        if (!QuantProAccess.allowsPlugin(c, QuantProAccess.PLUGIN_ID)) return null
        val cfg = config(c) ?: return null
        val url = cfg.url.newBuilder().addPathSegment("v1").addPathSegment(route).apply {
            if (market != null) addQueryParameter("market",market)
            if (symbol != null) addQueryParameter("symbol",symbol)
        }.build()
        return try {
            request(Request.Builder().url(url).header("Authorization","Bearer " + cfg.token).get().build())
                .takeIf { it.optInt("schema") == 1 && it.has("orders_enabled") && !it.optBoolean("orders_enabled",true) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    suspend fun health(c: Context): JSONObject? = backend(c,"health")
    suspend fun analyze(c: Context, market: String, symbol: String): Boolean =
        analyzeEvidence(c,market,symbol)?.optString("status")?.let { it != "research_unavailable" } == true

    internal suspend fun analyzeEvidence(c: Context, market: String, rawSymbol: String): JSONObject? {
        val symbol=QuantProviderStatus.normalize(market,rawSymbol)
        if (market !in setOf("NSE","BSE","CRYPTO","NFT")) return null
        if (market == "NFT") {
            if (QuantNftProvider.collectionId(symbol)==null && !QuantJournal.validSymbol(symbol)) return null
        } else if (!QuantJournal.validSymbol(symbol)) return null
        if (!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID)) return null
        var providerStatus="not_configured_or_invalid_identifier"
        val provider=if(market=="NFT") "coingecko_demo" else "twelvedata_daily"
        if (market == "NFT") {
            val req=withContext(Dispatchers.IO){QuantNftProvider.request(c,symbol)}
            if(req!=null) {
                try {
                    val raw=requestText(req,512_000L)
                    QuantNftProvider.parse(JSONObject(raw),symbol,System.currentTimeMillis())?.let {
                        return it.takeIf { QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) }
                    }
                    providerStatus="invalid_or_unavailable_data"
                } catch(e:CancellationException){throw e}
                  catch(e:HttpFailure){providerStatus=QuantProviderStatus.http(e.code)}
                  catch(_:Exception){providerStatus="network_or_invalid_response"}
            }
            if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID))return null
            val fallback=withContext(Dispatchers.IO){QuantLocalMarketStore.read(c,market,symbol)}
            return fallback?.let{QuantProviderStatus.attachFallback(it,providerStatus,provider)}
                ?: QuantProviderStatus.diagnostic(market,symbol,providerStatus,provider)
        }
        if (market in setOf("NSE","BSE")) {
            val req=withContext(Dispatchers.IO){QuantStockProvider.request(c,market,symbol)}
            if(req!=null) {
                try {
                    val raw=requestText(req,512_000L)
                    val evidence=withContext(Dispatchers.Default){
                        QuantStockProvider.parse(JSONObject(raw),market,symbol,System.currentTimeMillis(),QuantOnnxScorer::score)
                    }
                    if(evidence!=null)return evidence.takeIf{QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID)}
                    providerStatus="invalid_or_unavailable_data"
                } catch(e:CancellationException){throw e}
                  catch(e:HttpFailure){providerStatus=QuantProviderStatus.http(e.code)}
                  catch(_:Exception){providerStatus="network_or_invalid_response"}
            }
        }
        if (market == "CRYPTO") nativeAnalysis(c,symbol)?.let { return it }
        val report = backend(c,"analyze",market,symbol)
        if (report != null && report.optString("market") == market && report.optString("symbol") == symbol) {
            val evidence = researchEvidence(report,"optional_backend_unverified")
            if (evidence != null && QuantJournal.importReport(c,report.toString())) return if(market=="CRYPTO") evidence else QuantProviderStatus.attachFallback(evidence,providerStatus,provider)
        }
        if(market=="CRYPTO")return cachedAnalysis(c,symbol)
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID))return null
        val fallback=withContext(Dispatchers.IO){QuantLocalMarketStore.read(c,market,symbol)}
        return fallback?.let{QuantProviderStatus.attachFallback(it,providerStatus,provider)}
            ?: QuantProviderStatus.diagnostic(market,symbol,providerStatus,provider)
    }

    /** Only bounded numeric historical evidence is passed to the conversational model. */
    internal fun researchEvidence(report: JSONObject, route: String): JSONObject? = try {
        require(route in setOf("native_binance_1h","cached_native_binance_1h","optional_backend_unverified"))
        val market = report.getString("market")
        val symbol = report.getString("symbol")
        require(market in setOf("NSE","BSE","CRYPTO") && QuantJournal.validSymbol(symbol))
        require(route == "optional_backend_unverified" || market == "CRYPTO")
        require(report.optInt("schema") == 1 && report.optString("status") == "historical_research" &&
            report.opt("orders_enabled") == false)
        val metrics = report.getJSONObject("metrics")
        val at = java.time.Instant.parse(metrics.getString("as_of"))
        require(at.toEpochMilli() in 1..System.currentTimeMillis())
        val price = metrics.getDouble("last_close")
        require(price.isFinite() && price > 0)
        val result = JSONObject().put("source_route",route).put("market",market).put("symbol",symbol)
            .put("as_of",at.toString()).put("status","historical_research_only")
            .put("live_feed_verified",false).put("orders_enabled",false)
        val clean = JSONObject()
        for (key in listOf("last_close","sma20","sma50","rsi14_simple","return_volatility20_per_bar")) {
            val v = metrics.optDouble(key)
            if (v.isFinite()) clean.put(key,v)
        }
        result.put("metrics",clean)
        if (route != "optional_backend_unverified") {
            for (key in listOf("historical_scenario","model_forecast","scenario_evaluation")) {
                report.optJSONObject(key)?.let { result.put(key,it) }
            }
            report.optJSONObject("forecast_benchmark")?.let { benchmark ->
                if (benchmark.optString("status") == "retrospective_baseline_not_ai") {
                    val values = JSONObject().put("status","retrospective_baseline_not_ai")
                    for (key in listOf("samples","mae","persistence_mae","direction_accuracy")) {
                        val v = benchmark.optDouble(key)
                        if (v.isFinite()) values.put(key,v)
                    }
                    result.put("forecast_benchmark",values)
                }
            }
        }
        result
    } catch (_: Exception) { null }
    suspend fun quote(c: Context, market: String, symbol: String): Boolean {
        if (!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || !QuantJournal.validSymbol(symbol)) return false
        return try {
            if (market == "CRYPTO") {
                if (!Regex("[A-Z0-9]{1,24}").matches(symbol)) return false
                val url = "https://data-api.binance.vision/api/v3/ticker/24hr".toHttpUrlOrNull()!!.newBuilder().addQueryParameter("symbol",symbol).build()
                val data = request(Request.Builder().url(url).get().build())
                if (data.optString("symbol") != symbol) return false
                QuantJournal.acceptQuote(c,market,symbol,data.optDouble("lastPrice"),data.optLong("closeTime"),
                    "Binance public spot", "",data.optDouble("priceChangePercent"),false)
            } else if (market in setOf("NSE","BSE")) {
                val data = backend(c,"quote",market,symbol) ?: return false
                if (data.optString("market") != market || data.optString("symbol") != symbol || data.optString("status") != "snapshot") return false
                if (data.opt("delayed") !is Boolean) return false
                QuantJournal.acceptQuote(c,market,symbol,data.optDouble("price"),data.optLong("quote_at_ms"),
                    data.optString("source"),data.optString("currency"),Double.NaN,data.optBoolean("delayed",true))
            } else false
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }
}
