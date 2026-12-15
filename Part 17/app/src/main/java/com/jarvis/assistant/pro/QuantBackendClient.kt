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

    private suspend fun requestText(request: Request, maxBytes: Long = 64_000L): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) throw IOException("HTTP " + it.code)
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
    private suspend fun nativeAnalysis(c: Context, symbol: String): Boolean {
        if (!Regex("[A-Z0-9]{1,24}").matches(symbol)) return false
        return try {
            val url = "https://data-api.binance.vision/api/v3/klines".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("symbol",symbol).addQueryParameter("interval","1h")
                .addQueryParameter("limit","300").build()
            val raw = requestText(Request.Builder().url(url).get().build(), 256_000L)
            val capturedAt = System.currentTimeMillis()
            val report = withContext(Dispatchers.Default) {
                QuantNativeCore.report(symbol,QuantNativeCore.parse(raw,"1h",capturedAt),"1h")
            }
            val saved = QuantJournal.acceptNativeReport(c,report)
            if (saved) withContext(Dispatchers.IO) { QuantJournal.cacheHistory(c,symbol,raw,capturedAt) }
            saved
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }
    private suspend fun cachedAnalysis(c: Context, symbol: String): Boolean = try {
        val cached = withContext(Dispatchers.IO) { QuantJournal.cachedHistory(c,symbol) }
        if (cached == null) false else {
            val report = withContext(Dispatchers.Default) {
                QuantNativeCore.report(symbol,QuantNativeCore.parse(cached.first,"1h",cached.second),"1h")
            }
            QuantJournal.acceptNativeReport(c,report,cached=true)
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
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
    suspend fun analyze(c: Context, market: String, symbol: String): Boolean {
        if (market !in setOf("NSE","BSE","CRYPTO") || !QuantJournal.validSymbol(symbol)) return false
        if (!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID)) return false
        if (market == "CRYPTO" && nativeAnalysis(c,symbol)) return true
        val report = backend(c,"analyze",market,symbol)
        if (report != null && report.optString("market") == market && report.optString("symbol") == symbol &&
            QuantJournal.importReport(c,report.toString())) return true
        return market == "CRYPTO" && cachedAnalysis(c,symbol)
    }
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
