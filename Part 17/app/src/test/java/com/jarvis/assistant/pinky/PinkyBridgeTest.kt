package com.jarvis.assistant.pinky

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PinkyBridgeTest {
    private val app = "com.instagram.android"
    private val visible = "settled · Phone\nscreen 1080x2400 · app: Instagram (com.instagram.android) · keyboard hidden\n[37] button \"My reel\" @24,113"
    private val key = "LOCAL_TEST_TOKEN_0123456789"
    @Test fun appScopeAndLanguage() {
        val apps = mapOf(app to "Instagram", "com.whatsapp" to "WhatsApp")
        assertEquals(listOf(app),PinkyPlan.targets("ఇన్స్టాగ్రామ్‌లో రీల్ చెక్ చేయి",apps))
        assertEquals(listOf("com.whatsapp",app),PinkyPlan.targets("WhatsApp then Instagram",apps))
        assertTrue(PinkyPlan.targets("install a timer",apps).isEmpty())
        assertTrue(PinkyPlan.targets("ChatGPT",apps).isEmpty())
    }
    @Test fun checkScreen() {
        val view = PinkyPlan.screen(visible,app)
        assertTrue(PinkyPlan.evidence(view,"My reel"))
        assertFalse(PinkyPlan.evidence(view,"posted"))
        assertTrue(PinkyPlan.element(view,37).contains("My reel"))
        assertTrue(runCatching { PinkyPlan.element(view,38) }.isFailure)
        assertTrue(runCatching { PinkyPlan.screen(visible,"com.whatsapp") }.isFailure)
        assertTrue(runCatching { PinkyPlan.screen(visible.replace("keyboard hidden","locked"),app) }.isFailure)
        assertTrue(runCatching { PinkyPlan.screen(visible.replace("My reel","Password"),app) }.isFailure)
    }
    @Test fun acceptsOnlyTokenFromCommand() {
        assertEquals(key,PinkyClient.parseToken("claude mcp add --transport http pinky http://127.0.0.1:7465/mcp --header \"Authorization: Bearer $key\""))
        assertEquals("",PinkyClient.parseToken("not a command"))
        assertNull(PinkyClient.decode("""{"id":5,"result":{}}""",1))
    }
    @Test fun sessionAndReleaseThroughSimulatedPinky() {
        val calls = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("http://127.0.0.1:7465/mcp",req.url.toString())
            assertEquals("Bearer $key",req.header("Authorization"))
            val reply = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            if (req.method == "DELETE") {
                calls.add("DELETE")
                reply.body("".toResponseBody()).build()
            } else {
                val buffer = Buffer()
                req.body!!.writeTo(buffer)
                val rpc = JSONObject(buffer.readUtf8())
                val method = rpc.getString("method")
                val params = rpc.getJSONObject("params")
                val call = if (method=="tools/call") params.getString("name") else method
                calls.add(call)
                if (method!="initialize") assertEquals("session",req.header("Mcp-Session-Id"))
                if (call=="phone_connect") {
                    val args = params.getJSONObject("arguments")
                    assertFalse(args.getBoolean("own_screen"))
                    assertTrue(args.getBoolean("read_only"))
                    assertEquals(app,args.getJSONArray("apps").getString(0))
                }
                val result = JSONObject().put("protocolVersion","2025-06-18")
                    .put("content",JSONArray().put(JSONObject().put("type","text").put("text",visible)))
                val payload = JSONObject().put("id",rpc.optInt("id")).put("result",result).toString()
                if (method=="initialize") reply.header("Mcp-Session-Id","session").body(payload.toResponseBody()).build()
                else reply.header("Content-Type","text/event-stream").body("event: message\ndata: $payload\n\n".toResponseBody()).build()
            }
        }.build()
        kotlinx.coroutines.runBlocking {
            PinkyClient(key,http).use { client ->
                val answer = PinkyPlan.runPlan(client,"Check Instagram for My reel",listOf(app),true,{}) { actual,view,_ ->
                    assertEquals(app,actual)
                    assertTrue(view.contains("My reel"))
                    JSONObject().put("action","done").put("evidence","My reel").put("summary","Found label")
                }
                assertTrue(answer.contains("Found label"))
                client.done=true
            }
        }
        assertEquals(listOf("initialize","notifications/initialized","phone_connect","phone_launch","phone_observe","phone_observe","phone_release","DELETE"),calls)
    }
    @Test fun unauthorizedStops() {
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor {
            requests++
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(401).message("No").body("".toResponseBody()).build()
        }.build()
        val error = runCatching { PinkyClient(key,http).use { it.open(listOf(app),true) } }.exceptionOrNull()
        assertTrue(error is PinkyProblem)
        assertEquals(1,requests)
    }
}
