package com.jarvis.assistant.pro

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One explicitly selected public spot stream; no private account or order access. */
internal object QuantPublicStream {
    data class Tick(val price:Double,val at:Long,val id:Long)
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10,TimeUnit.SECONDS).build()
    internal fun parse(raw:String,symbol:String,now:Long):Tick? = try {
        require(raw.length<=8192)
        val o=JSONObject(raw)
        require(o.getString("e")=="aggTrade" && o.getString("s")==symbol)
        val at=o.getLong("T"); val event=o.getLong("E"); val id=o.getLong("a"); val price=o.getDouble("p")
        require(at in 1..now && now-at<=120000 && event>=at && event<=now+5000 &&
            id>=0 && price.isFinite() && price>0)
        Tick(price,at,id)
    } catch (_:Exception){null}

    suspend fun watch(context:Context,symbol:String,onState:(String)->Unit,onTick:(Tick)->Unit) {
        require(Regex("[A-Z0-9]{1,24}").matches(symbol))
        var lastId=-1L; var lastAt=0L; var backoff=2000L
        while(currentCoroutineContext().isActive && QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID)){
            onState("Connecting public stream · "+symbol)
            val messages=Channel<Tick>(Channel.CONFLATED)
            val url="wss://data-stream.binance.vision:443/ws/"+symbol.lowercase(Locale.ROOT)+"@aggTrade"
            val ws=client.newWebSocket(Request.Builder().url(url).build(),object:WebSocketListener(){
                override fun onMessage(webSocket:WebSocket,text:String){
                    parse(text,symbol,System.currentTimeMillis())?.let{messages.trySend(it)}
                }
                override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){messages.close()}
                override fun onClosed(webSocket:WebSocket,code:Int,reason:String){messages.close()}
                override fun onClosing(webSocket:WebSocket,code:Int,reason:String){messages.close()}
            })
            try {
                while(currentCoroutineContext().isActive && QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID)){
                    val tick=withTimeoutOrNull(35000L){messages.receiveCatching().getOrNull()} ?: break
                    if(tick.id<=lastId || tick.at<lastAt || System.currentTimeMillis()-tick.at>120000) continue
                    lastId=tick.id; lastAt=tick.at; backoff=2000L
                    onState("Public trades · "+symbol+" · sampled")
                    onTick(tick)
                    delay(1000)
                }
            } catch(e:CancellationException){throw e}
            finally {ws.cancel();messages.cancel()}
            if(!QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID)) break
            onState("Stream disconnected · retrying")
            delay(backoff);backoff=(backoff*2).coerceAtMost(60000L)
        }
    }
}
