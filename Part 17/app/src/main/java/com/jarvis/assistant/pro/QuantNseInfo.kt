package com.jarvis.assistant.pro

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Explicit personal informational display only. No model, persistence, quote journal or trading integration. */
internal object QuantNseInfo {
    const val endpoint="https://mcp.nseindia.in/cmmkt/mcp"
    private const val MAX=96_000L
    private val versions=setOf("2024-11-05","2025-03-26","2025-06-18","2025-11-25")
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
        .callTimeout(15,TimeUnit.SECONDS).build()
    data class Selection(val tool:String,val key:String,val value:String)
    data class Snapshot(val selection:Selection,val text:String,val retrievedAt:Long)
    private data class Reply(val json:JSONObject?,val session:String?)
    fun select(raw:String):Selection? {
        val symbol=QuantProviderStatus.normalize("NSE",raw)
        return when(symbol) {
            "NIFTY50" -> Selection("cm_get_index_quote","indexName","NIFTY 50")
            "BANKNIFTY" -> Selection("cm_get_index_quote","indexName","NIFTY BANK")
            else -> if(Regex("[A-Z0-9][A-Z0-9&._-]{0,23}").matches(symbol))
                Selection("cm_get_stock_quote","symbol",symbol) else null
        }
    }
    internal fun args(selection:Selection,tool:JSONObject):JSONObject {
        require(tool.getString("name")==selection.tool)
        val schema=tool.getJSONObject("inputSchema")
        require(schema.optString("type")=="object")
        val prop=schema.getJSONObject("properties").getJSONObject(selection.key)
        require(prop.optString("type")=="string")
        val required=schema.optJSONArray("required")
        if(required!=null) for(i in 0 until required.length()) require(required.getString(i)==selection.key)
        return JSONObject().put(selection.key,selection.value)
    }
    internal fun checked(json:JSONObject,id:Int):JSONObject {
        require(json.optString("jsonrpc")=="2.0" && json.opt("id") is Number && json.getInt("id")==id)
        require(!json.has("error"))
        return json.getJSONObject("result")
    }
    internal fun display(result:JSONObject):String {
        require(!result.optBoolean("isError",false))
        val data=result.optJSONObject("structuredContent")
        if(data!=null) {
            require(!data.has("error") || data.isNull("error"))
            require(data.length()>0)
            return data.toString(2).also{require(it.length in 1..48_000)}
        }
        val content=result.getJSONArray("content")
        val parts=(0 until content.length()).mapNotNull { i ->
            val item=content.getJSONObject(i)
            if(item.optString("type")=="text") item.getString("text") else null
        }
        require(parts.isNotEmpty())
        val text=parts.joinToString("\n")
        require(text.isNotBlank() && text.length<=48_000)
        // Treat provider text as untrusted display data, not instructions or a validated live quote.
        val parsed=runCatching{JSONObject(text)}.getOrNull()
        require(parsed==null || !parsed.has("error") || parsed.isNull("error"))
        return text
    }
    private suspend fun post(method:String,params:JSONObject?,id:Int?,session:String?,version:String?):Reply =
        suspendCancellableCoroutine { cont ->
            val payload=JSONObject().put("jsonrpc","2.0").put("method",method)
            if(id!=null)payload.put("id",id)
            if(params!=null)payload.put("params",params)
            val builder=Request.Builder().url(endpoint)
                .header("Accept","application/json, text/event-stream")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
            if(session!=null)builder.header("Mcp-Session-Id",session)
            if(version!=null)builder.header("MCP-Protocol-Version",version)
            val call=client.newCall(builder.build())
            cont.invokeOnCancellation{call.cancel()}
            call.enqueue(object:Callback {
                override fun onFailure(call:Call,e:IOException){if(cont.isActive)cont.resumeWithException(e)}
                override fun onResponse(call:Call,response:Response){
                    try {
                        val value=response.use { r ->
                            require(r.isSuccessful){"NSE HTTP "+r.code}
                            val sid=r.header("Mcp-Session-Id")?.also { require(it.length in 1..256 && it.all{c->c.code in 33..126}) }
                            if(id==null) Reply(null,sid)
                            else {
                                val body=r.body ?: error("Empty response")
                                val type=body.contentType()?.toString().orEmpty()
                                val source=body.source()
                                val json=if(type.startsWith("text/event-stream",true)){
                                    var remaining=MAX
                                    val event=StringBuilder()
                                    var found:JSONObject?=null
                                    while(remaining>0 && found==null && !source.exhausted()){
                                        val line=source.readUtf8LineStrict(remaining)
                                        remaining-=line.toByteArray(Charsets.UTF_8).size+1
                                        require(remaining>=0)
                                        if(line.startsWith("data:")){
                                            if(event.isNotEmpty())event.append('\n')
                                            event.append(line.removePrefix("data:").trimStart())
                                        } else if(line.isEmpty() && event.isNotEmpty()){
                                            val candidate=JSONObject(event.toString())
                                            event.setLength(0)
                                            if(candidate.opt("id") is Number && candidate.optInt("id")==id)found=candidate
                                        }
                                    }
                                    requireNotNull(found){"No matching SSE response"}
                                } else {
                                    require(type.startsWith("application/json",true)){"Unexpected response type"}
                                    require(!source.request(MAX+1)){"Response too large"}
                                    JSONObject(body.string())
                                }
                                Reply(json,sid)
                            }
                        }
                        if(cont.isActive)cont.resume(value)
                    }catch(e:Exception){if(cont.isActive)cont.resumeWithException(e)}
                }
            })
        }
    suspend fun fetch(raw:String):Snapshot {
        val selection=requireNotNull(select(raw)){"Invalid NSE identifier"}
        val init=post("initialize",JSONObject().put("protocolVersion","2025-03-26")
            .put("capabilities",JSONObject()).put("clientInfo",JSONObject().put("name","JARVIS Quant Info").put("version","1.0")),1,null,null)
        val version=checked(requireNotNull(init.json),1).getString("protocolVersion")
        require(version in versions)
        val session=init.session
        post("notifications/initialized",null,null,session,version)
        val listed=checked(requireNotNull(post("tools/list",JSONObject(),2,session,version).json),2).getJSONArray("tools")
        val matches=(0 until listed.length()).map{listed.getJSONObject(it)}.filter{it.optString("name")==selection.tool}
        require(matches.size==1){"Requested informational tool unavailable"}
        val parameters=args(selection,matches.single())
        val reply=checked(requireNotNull(post("tools/call",JSONObject().put("name",selection.tool).put("arguments",parameters),3,session,version).json),3)
        return Snapshot(selection,display(reply),System.currentTimeMillis())
    }
}
