package com.jarvis.assistant.network

import android.util.Base64
import android.util.Log
import android.os.Trace
import android.os.SystemClock
import com.jarvis.assistant.util.CoreDiagnostics
import com.jarvis.assistant.audio.FreshPcmBuffer
import com.jarvis.assistant.data.model.*
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class GeminiLiveWebSocket(
    private val apiKey: String,
    private val model: String,
    private val voiceName: String,
    private val systemPrompt: String,
    private val spokenLanguage: String = GeminiConstants.DEFAULT_LANGUAGE,
    private val listener: Listener
) {
    interface Listener {
        fun onConnectionStateChanged(status: String)
        fun onAudioDataReceived(pcmData: ByteArray)
        fun onTransportRetired() {}
        fun onAssistantTextReceived(textChunk: String)
        fun onUserTextReceived(textChunk: String)
        fun onInterrupted()
        fun onTurnCompleted()
        fun onError(message: String, isFatal: Boolean = false, errorCode: String? = null)
        // callId is an opaque local ticket, not the provider's reusable call ID.
        fun onToolCall(callId: String, name: String, args: JSONObject)
    }

    companion object {
        private const val TAG = "GeminiLiveWebSocket"
        private const val SETUP_TIMEOUT_MS = 15_000L
        // Shared OkHttpClient across all sessions — reuses connection pool, DNS cache, and TLS sessions
        private val sharedClient = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .pingInterval(60, TimeUnit.SECONDS)
            .build()
    }

    private val client = sharedClient

    @Volatile private var activeModel: String = when (model) {
        GeminiConstants.MODEL_3_8_LIVE -> GeminiConstants.MODEL_3_8_LIVE
        GeminiConstants.MODEL_3_1_FLASH_AGENT -> GeminiConstants.MODEL_3_1_FLASH
        else -> if (model.isNotBlank() && !model.contains("2.5")) model else GeminiConstants.DEFAULT_MODEL
    }

    private val rejectedLiveModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var webSocket: WebSocket? = null
    private val connectionGate = LiveConnectionGate()
    internal class AudioRoute internal constructor(val epoch: Long)
    private val pendingPcm = FreshPcmBuffer()
    private var audioRoute: AudioRoute? = null
    private var microphoneMuted = false
    private val turnBoundary = LiveTurnBoundary()
    private val toolCalls = LiveToolCalls()
    private val toolLeases = LiveToolLease()
    private val isManuallyStopped = AtomicBoolean(false)
    private var coroutineScope: CoroutineScope? = null

    private var handshakeJob: Job? = null
    private var sessionRenewalJob: Job? = null
    private var sessionRenewalDeadline = Long.MAX_VALUE
    private var reconnectJob: Job? = null
    private val recovery=LiveRecovery()
    @Synchronized fun retryTransport() = !isManuallyStopped.get() && recovery.expedite()
    @Volatile var promptProvider: (() -> String)? = null

    fun isSessionReady(): Boolean = connectionGate.isReady()

    @Synchronized fun connect(scope: CoroutineScope) {
        if (!connectionGate.isTerminal(connectionGate.epoch())) return
        reconnectJob?.cancel()
        reconnectJob = null
        recovery.reset()
        coroutineScope = scope
        isManuallyStopped.set(false)
        rejectedLiveModels.clear()
        initiateConnection()
    }

    @Synchronized private fun initiateConnection() {
        if(isManuallyStopped.get()) return
        if (apiKey.isBlank()) {
            Log.e(TAG, "Gemini API Key is empty. Aborting connection.")
            listener.onError("Gemini API Key is missing. Please configure it in Settings.", isFatal = true, errorCode = "API_KEY_MISSING")
            listener.onConnectionStateChanged("OFFLINE")
            return
        }

        val epoch = connectionGate.begin()
        openAudioRoute(epoch)
        listener.onConnectionStateChanged("CONNECTING...")

        try {
            val url = "${GeminiConstants.WS_BASE_URL}?key=$apiKey"
            val request = Request.Builder()
                .url(url)
                .build()

            val setupStarted = CoreDiagnostics.start()
            turnBoundary.reset()
            toolCalls.reset()
            toolLeases.open(epoch)
            webSocket = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    synchronized(this@GeminiLiveWebSocket) {
                        if (isManuallyStopped.get() || !connectionGate.socketOpened(epoch)) return
                        Log.d(TAG, "WebSocket connected to Gemini Live. Sending BidiSetup...")
                        listener.onConnectionStateChanged("CONFIGURING...")
                        // Fail promptly if setup cannot enter the socket's send queue.
                        val queued = try { sendSetupMessage(webSocket) } catch (_: Exception) { false }
                        if (!queued) failPendingHandshake(epoch)
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncomingMessage(text, epoch, setupStarted)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleIncomingMessage(bytes.utf8(), epoch, setupStarted)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    synchronized(this@GeminiLiveWebSocket) {
                        val wasReady = connectionGate.isReady()
                        if (isManuallyStopped.get() || !connectionGate.closing(epoch)) return
                        closeAudioRoute()
                        toolLeases.close(epoch)
                        stopTimers()
                        notifyTransportRetired(wasReady)
                        Log.d(TAG, "WebSocket closing: $code")
                        webSocket.close(1000, null)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    synchronized(this@GeminiLiveWebSocket) {
                        if (isManuallyStopped.get() || !finishAttempt(epoch)) return
                        Log.d(TAG, "WebSocket closed: $code")

                        val isApiKeyError = reason.contains("API_KEY_INVALID", ignoreCase = true) ||
                                           reason.contains("API key not valid", ignoreCase = true) ||
                                           reason.contains("API key", ignoreCase = true) ||
                                           reason.contains("key invalid", ignoreCase = true)
                        if (isApiKeyError) {
                            Log.e(TAG, "Gemini rejected session due to invalid API key (code=$code)")
                            listener.onError("Invalid API Key: Google rejected the key. Please verify your Gemini API key in Settings.", isFatal = true, errorCode = "API_KEY_INVALID")
                            listener.onConnectionStateChanged("ERROR • INVALID KEY")
                            return
                        }

                        val isQuotaError = reason.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                                           reason.contains("quota", ignoreCase = true)
                        if (isQuotaError) {
                            Log.w(TAG, "Gemini rate-limited or connection collision (code=$code). Retrying in cooldown...")
                            listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                            scheduleReconnect(60_000L, providerCooldown = true)
                            return
                        }

                        if (LiveMaintenance.isInactivityClose(code, reason)) {
                            listener.onConnectionStateChanged("RECONNECTING...")
                            scheduleReconnect()
                            return
                        }

                        if (code == 1008) {
                            val isModelError = reason.contains("BidiGenerateContent", ignoreCase = true) ||
                                               reason.contains("not found", ignoreCase = true) ||
                                               reason.contains("not supported", ignoreCase = true)
                            if (isModelError) {
                                rejectedLiveModels.add(activeModel)
                                listener.onConnectionStateChanged("RECONNECTING...")
                                scheduleReconnect(discoverAlternative = true)
                                return
                            }
                            listener.onError("Gemini setup was rejected. Check the selected model and Settings.", isFatal = true, errorCode = "SETUP_REJECTED")
                            listener.onConnectionStateChanged("OFFLINE")
                        } else if (!isManuallyStopped.get()) {
                            listener.onConnectionStateChanged("RECONNECTING...")
                            scheduleReconnect()
                        } else {
                            listener.onConnectionStateChanged("OFFLINE")
                        }
                    }

                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code ?: 0
                    synchronized(this@GeminiLiveWebSocket) {
                        if (isManuallyStopped.get() || !finishAttempt(epoch)) {
                            runCatching { response?.body?.close() }
                            return
                        }
                    }
                    val responseBody = try { response?.body?.string() } catch (_: Exception) { null }
                    val errorMsg = t.message ?: "WebSocket connection failure"
                    synchronized(this@GeminiLiveWebSocket) {
                        if (isManuallyStopped.get() || !connectionGate.isTerminal(epoch)) return
                        Log.e(TAG, "WebSocket failure: code=$code, type=${t.javaClass.simpleName}")

                        val isApiKeyError = code == 400 || code == 401 || code == 403 ||
                                errorMsg.contains("400") || errorMsg.contains("403") || errorMsg.contains("401") ||
                                errorMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                                errorMsg.contains("API key not valid", ignoreCase = true) ||
                                (responseBody?.contains("API_KEY_INVALID", ignoreCase = true) == true) ||
                                (responseBody?.contains("API key not valid", ignoreCase = true) == true)

                        val isQuotaError = code == 429 ||
                                errorMsg.contains("429") ||
                                errorMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                                errorMsg.contains("quota", ignoreCase = true) ||
                                (responseBody?.contains("RESOURCE_EXHAUSTED", ignoreCase = true) == true)

                        if (isApiKeyError) {
                            Log.e(TAG, "Fatal failure: Invalid API Key (HTTP $code)")
                            listener.onError("Invalid API Key: Google rejected the key. Please verify your Gemini API key in Settings.", isFatal = true, errorCode = "API_KEY_INVALID")
                            listener.onConnectionStateChanged("ERROR • INVALID KEY")
                            return
                        }

                        // Respect provider-recommended cooldowns for quota and temporary HTTP outages.
                        val cooldown = LiveStreamGuard.retryCooldownMs(
                            code, isQuotaError, response?.header("Retry-After"), responseBody
                        )
                        if (cooldown != null) {
                            Log.w(TAG, "Gemini temporarily unavailable (HTTP $code); retrying after cooldown")
                            listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                            scheduleReconnect(cooldown, providerCooldown = true)
                            return
                        }

                        if (code == 404 || code == 410) {
                            rejectedLiveModels.add(activeModel)
                            listener.onConnectionStateChanged("RECONNECTING...")
                            scheduleReconnect(discoverAlternative = true)
                            return
                        }

                        if (!isManuallyStopped.get()) {
                            val dns = t is java.net.UnknownHostException || errorMsg.contains("Unable to resolve host",true)
                            scheduleReconnect()
                            listener.onConnectionStateChanged("RECONNECTING...")
                            listener.onError(if(dns) "Gemini address unavailable. Check Wi-Fi or mobile data. Retrying automatically."
                                else "Connection lost. Retrying automatically.", false, if(dns) "DNS_ERROR" else "CONNECTION_ERROR")
                        } else {
                            listener.onConnectionStateChanged("OFFLINE")
                        }
                    }
                }
            })
            armHandshake(epoch)
        } catch (e: Exception) {
            val failed = webSocket
            if (finishAttempt(epoch)) failed?.cancel()
            Log.e(TAG, "Error initiating WebSocket connection: ${e.javaClass.simpleName}")
            listener.onError("Connection failed. Check network and Settings.", isFatal = true, errorCode = "CONNECTION_FAILED")
            listener.onConnectionStateChanged("OFFLINE")
        }
    }

    private fun sendSetupMessage(ws: WebSocket): Boolean {
        val effectivePrompt = promptProvider?.invoke() ?: systemPrompt
        val setup = JSONObject().apply {
            put("setup", JSONObject().apply {
                put("model", activeModel)
                LiveStreamGuard.requestTranscripts(this, spokenLanguage)
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", effectivePrompt)))
                })
                put("generation_config", JSONObject().apply {
                    put("response_modalities", JSONArray().put("AUDIO"))
                    put("speech_config", JSONObject().apply {
                        put("voice_config", JSONObject().apply {
                            put("prebuilt_voice_config", JSONObject().apply {
                                put("voice_name", voiceName)
                            })
                        })
                        LiveStreamGuard.outputLanguageCode(spokenLanguage)?.let { put("language_code", it) }
                    })
                    put("temperature", 0.6)
                    // Gemini 2.5 Flash native audio has thinking enabled by default (budget=2048),
                    // which causes a 2-3 second delay before generating speech.
                    // Setting thinking_budget to 0 disables chain-of-thought, yielding instant (<1s) conversational response.
                    if (activeModel.contains("2.5")) {
                        put("thinking_config", JSONObject().apply {
                            put("thinking_budget", 0)
                        })
                    }
                })
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", JSONArray().apply {
                        // Native development only opens a reviewed workflow; never authorizes GitHub writes.
                        put(JSONObject().apply {
                            put("name", "native_development")
                            put("description", "For an explicit user request to discover feature ideas, plan selected feature IDs, read JARVIS native source, upgrade JARVIS itself, repair its own code, or add a native feature, or create a separate JARVIS plugin. create_plugin prepares a plugin file or offline draft, not a native upgrade. discover_tools searches the public web, GitHub, npm and Maven for useful tools and libraries without installation or execution. Discovery and planning are read-only. prepare_features opens the existing reviewed builder for explicitly requested numbered features. Other development operations also open the builder. Does not approve, test, push or install changes. For Telugu or English requests use this tool, not general app-opening or PC coding tools.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("operation", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().put("read_source").put("self_upgrade").put("self_repair").put("add_feature").put("discover_features").put("plan_features").put("prepare_features").put("create_plugin").put("discover_tools"))
                                    })
                                    put("search_keywords", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "For discover_tools: concise English search terms derived from the user's actual request; do not include personal data or secrets.")
                                    })
                                    put("page", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "For discover_tools: registry results page, default 1; ask for the next page for more results (1–100).")
                                    })
                                    put("plugin_category", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().put("tools").put("apps").put("games").put("skills").put("coding"))
                                        put("description", "For create_plugin: tools for documented web APIs, apps or games for offline HTML, skills or coding for instructions.")
                                    })
                                    put("feature_ids", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "For plan_features or prepare_features: comma-separated numeric IDs explicitly selected by the user from discovery results, for example 2,4.")
                                    })
                                    put("path", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional exact relative Kotlin or resource file clearly identified by the user. Many reviewed modules are available; protected core files cannot be modified. If uncertain omit path; the app suggests related files for review.")
                                    })
                                })
                                put("required", JSONArray().put("operation"))
                            })
                        })

                        // 1. open_app
                        put(JSONObject().apply {
                            put("name", "open_app")
                            put("description", "Opens an app installed on the user's phone, e.g. YouTube, WhatsApp, Camera, Settings. If multiple instances exist, app_number specifies 1 or 2.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("app_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The name of the app to open (e.g. \"YouTube\", \"WhatsApp\", \"Instagram\").")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) when opening a dual/cloned app instance.")
                                    })
                                })
                                put("required", JSONArray().put("app_name"))
                            })
                        })

                        // 2. open_website
                        put(JSONObject().apply {
                            put("name", "open_website")
                            put("description", "Opens one or more websites/URLs in Google Chrome in separate tabs. Use whenever the user asks to open a website, visit a URL, or open multiple websites/URLs in different tabs (e.g. \"open github.com and names21st.dev in different tabs\", \"open website google.com\", \"open vercel.com\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("urls", JSONObject().apply {
                                        put("type", "ARRAY")
                                        put("description", "Array of website URLs or domain names to open, each in its own tab (e.g. [\"github.com\", \"names21st.dev\"]).")
                                        put("items", JSONObject().apply { put("type", "STRING") })
                                    })
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional string containing the website URL(s) or query.")
                                    })
                                })
                            })
                        })

                        // 3. search_in_chrome
                        put(JSONObject().apply {
                            put("name", "search_in_chrome")
                            put("description", "Opens Google Chrome and searches for a topic/question, or opens a website URL in a tab (e.g. \"search xyz in Chrome\", \"google xyz\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Query or topic to search in Google Chrome, or website URL.")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 4. search_and_play_youtube
                        put(JSONObject().apply {
                            put("name", "search_and_play_youtube")
                            put("description", "Searches YouTube and IMMEDIATELY OPENS AND PLAYS the requested video or song. Use whenever the user directly commands you to PLAY a video or song (e.g. \"play Tum Hi Ho\", \"play Believer on YouTube\", \"play XYZ song or youtube\", \"YouTube pe Arijit Singh chalao\", \"Jarvis video play karo\"). CRITICAL RULE: If the user says 'play', ALWAYS use search_and_play_youtube, NEVER use search_youtube. STRICT PROHIBITION: NEVER use this tool when the user is casually conversing or humming without an explicit play command.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "What video/song to search for and immediately play, e.g. \"Tum Hi Ho Arijit Singh\".")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 5. search_youtube
                        put(JSONObject().apply {
                            put("name", "search_youtube")
                            put("description", "Opens YouTube and searches for a topic/query, displaying the SEARCH RESULTS SCREEN ONLY WITHOUT auto-playing or tapping any video. Use ONLY when the user explicitly asks to SEARCH on YouTube without asking to play (e.g. \"search this on YouTube\", \"YouTube pe search karo xyz\", \"search Python tutorial on YouTube\"). NEVER use this tool when the user says to play a video or song.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The query/topic to search on YouTube, e.g. \"Python tutorial\", \"latest news\".")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 6. youtube_accessibility_action
                        put(JSONObject().apply {
                            put("name", "youtube_accessibility_action")
                            put("description", "Performs an in-app YouTube action using accessibility: skipping an ad ('skip_ad'), liking the video ('like'), subscribing to the channel ('subscribe'), opening the channel ('open_channel'), or toggling fullscreen ('fullscreen').")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("skip_ad"); put("like"); put("subscribe"); put("open_channel"); put("fullscreen"); put("click_first")
                                        })
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 7. media_playback_control
                        put(JSONObject().apply {
                            put("name", "media_playback_control")
                            put("description", "Controls whatever video/audio is currently playing (e.g. YouTube): play, pause, next, previous, stop.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray().apply {
                                            put("play"); put("pause"); put("next"); put("previous"); put("stop")
                                        })
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 8. send_whatsapp_message
                        put(JSONObject().apply {
                            put("name", "send_whatsapp_message")
                            put("description", "Opens WhatsApp and queues sending a text to a named contact (e.g. \"message Rahul that I will be late\"). The tool response distinguishes opening/queuing from a verified send; inspect the current chat before claiming the message was sent. If 2 WhatsApp apps exist and app_number is not specified, ask the user which one.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("recipient_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Name of the contact as spoken by the user (e.g. \"Rahul\", \"Priya\", \"Dad\").")
                                    })
                                    put("message", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The text message content to send to the recipient.")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) if dual WhatsApp is installed.")
                                    })
                                    put("confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if user already confirmed sending.")
                                    })
                                })
                                put("required", JSONArray().apply { put("recipient_name"); put("message") })
                            })
                        })

                        // 9. whatsapp_call
                        put(JSONObject().apply {
                            put("name", "whatsapp_call")
                            put("description", "Initiates a WhatsApp voice call or WhatsApp video call to a contact (e.g. \"WhatsApp call Mom\", \"WhatsApp video call Rahul\").")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("recipient_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Name of the contact to call as spoken by the user.")
                                    })
                                    put("call_type", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "\"voice\" for voice call or \"video\" for video call.")
                                    })
                                    put("app_number", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based index (1 or 2) if dual WhatsApp is installed.")
                                    })
                                    put("confirmed", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if user already confirmed calling.")
                                    })
                                })
                                put("required", JSONArray().apply { put("recipient_name"); put("call_type") })
                            })
                        })

                        // 10. call_contact
                        put(JSONObject().apply {
                            put("name", "call_contact")
                            put("description", "Places a standard phone call to a saved contact by spoken name, e.g. \"call mom\", \"call Rahul\", \"phone Dad\".")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("contact_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The contact's name as the user said it, e.g. \"mom\", \"Rahul\".")
                                    })
                                })
                                put("required", JSONArray().put("contact_name"))
                            })
                        })

                        // 11. set_volume
                        put(JSONObject().apply {
                            put("name", "set_volume")
                            put("description", "Adjusts media volume on device. Supports relative commands ('increase', 'decrease') or exact level ('set').")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Action to perform: 'increase', 'decrease', or 'set'.")
                                        put("enum", JSONArray().put("increase").put("decrease").put("set"))
                                    })
                                    put("percentage", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Required for action set: exact integer from 0 to 100. Omit for increase or decrease.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 12. set_brightness
                        put(JSONObject().apply {
                            put("name", "set_brightness")
                            put("description", "Adjusts screen brightness on device. Supports relative commands ('increase', 'decrease') or exact level ('set').")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("action", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Action to perform: 'increase', 'decrease', or 'set'.")
                                        put("enum", JSONArray().put("increase").put("decrease").put("set"))
                                    })
                                    put("percentage", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Required for action set: exact integer from 0 to 100. Omit for increase or decrease.")
                                    })
                                })
                                put("required", JSONArray().put("action"))
                            })
                        })

                        // 13. builtin_chrome_search
                        put(JSONObject().apply {
                            put("name", "builtin_chrome_search")
                            put("description", "Performs invisible, background web research using JARVIS's built-in Chrome engine. Use whenever the user asks a question, topic, real-time factual query, news, weather, or live information that you don't know off-hand.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("query", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Search query or topic to look up on the web.")
                                    })
                                })
                                put("required", JSONArray().put("query"))
                            })
                        })

                        // 14. go_to_background
                        put(JSONObject().apply {
                            put("name", "go_to_background")
                            put("description", "Sends JARVIS to the background, minimizes the app to the home screen, and enters standby wake-word listening. Use immediately whenever user says 'go to background', 'go background', 'minimize', 'close', 'background me jao', 'go to home screen', 'go to sleep', or 'enter standby'.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 15. set_flashlight
                        put(JSONObject().apply {
                            put("name", "set_flashlight")
                            put("description", "Turns the phone's torch or flashlight on or off. ALWAYS call this tool unconditionally whenever the user commands to turn on, enable, turn off, or disable the torch/flashlight (e.g. \"turn on flash lite\", \"turn on flashlight\", \"turn off flashlight\", \"torch on\", \"torch off\", \"torch chalu karo\", \"torch band karo\"). NEVER claim it is already on or off without calling this tool.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("enabled", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True to turn on the torch/flashlight, false to turn it off.")
                                    })
                                })
                                put("required", JSONArray().put("enabled"))
                            })
                        })

                        // 16. click_ui_element
                        put(JSONObject().apply {
                            put("name", "click_ui_element")
                            put("description", "Clicks or toggles a specific UI button, switch, link, icon, tab, or element. Prefer a unique current element_id or target_name. When Screen Share is active, normalized coordinates x/y (0-1000) may be used for a clearly visible unlabeled target; the tool checks the hit target and returns whether a screen change was verified. Never treat a dispatched gesture alone as proof of success.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("target_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Label, text, icon name, or description of the UI element to click (e.g., 'Generate', 'Arrow', 'Video', 'Search', 'Install').")
                                    })
                                    put("x", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized X coordinate (0-1000) of the visual center of the element on screen.")
                                    })
                                    put("y", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized Y coordinate (0-1000) of the visual center of the element on screen.")
                                    })
                                    put("element_id", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Optional 1-based element ID if known from current screen state summary.")
                                    })
                                    put("is_toggle", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "True if flipping a toggle switch or checkbox.")
                                    })
                                    put("description", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Additional visual context.")
                                    })
                                })
                                put("required", JSONArray().put("target_name"))
                            })
                        })

                        // 17. type_text
                        put(JSONObject().apply {
                            put("name", "type_text")
                            put("description", "Types text into a grounded input field. The result is successful only when the text is read back from the target; a clipboard paste or dispatched gesture alone is not proof. For Google Flow, use the named prompt field or, only with a confirmed live Screen Share frame, current normalized x/y coordinates of the visible prompt box. Never report text entered unless success=true and verified=true.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("text", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The exact text query or prompt to type.")
                                    })
                                    put("x", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized X coordinate (0-1000) of the text box center on screen.")
                                    })
                                    put("y", JSONObject().apply {
                                        put("type", "INTEGER")
                                        put("description", "Normalized Y coordinate (0-1000) of the text box center on screen.")
                                    })
                                    put("target_input_name", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional name or hint of the input field (e.g., 'What do you want to create', 'Search').")
                                    })
                                    put("submit", JSONObject().apply {
                                        put("type", "BOOLEAN")
                                        put("description", "Whether to submit or press enter after typing.")
                                    })
                                })
                                put("required", JSONArray().put("text"))
                            })
                        })

                        // 18. scroll_screen
                        put(JSONObject().apply {
                            put("name", "scroll_screen")
                            put("description", "Scrolls the active screen in a given direction to reveal elements that are offscreen. Supports gentle line-by-line scrolling for inspecting photos and lists.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("direction", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Direction to scroll: 'down', 'up', 'left', or 'right'.")
                                    })
                                    put("distance", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Optional scroll distance: 'small' (gentle line-by-line scroll, moves 1-2 rows at a time with zero fling, mandatory for browsing photos and documents), 'medium' (half screen), or 'large' (full page). Defaults to 'small'.")
                                    })
                                })
                                put("required", JSONArray().put("direction"))
                            })
                        })

                        // 19. press_key
                        put(JSONObject().apply {
                            put("name", "press_key")
                            put("description", "Executes system-level navigation gestures: 'back', 'home', or 'recents'.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("key", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "The system action: 'back', 'home', or 'recents'.")
                                    })
                                })
                                put("required", JSONArray().put("key"))
                            })
                        })

                        // 20. task_completed
                        put(JSONObject().apply {
                            put("name", "task_completed")
                            put("description", "Call this tool only after the user's requested task is visibly confirmed complete. Do not call it right after typing into a search bar; when searching for a chat or file, first open the matching result and verify the resulting screen.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject().apply {
                                    put("summary", JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Brief summary of what was completed (e.g., 'Opened Bharat's chat on Telegram.').")
                                    })
                                })
                                put("required", JSONArray().put("summary"))
                            })
                        })

                        // 21. inspect_screen
                        put(JSONObject().apply {
                            put("name", "inspect_screen")
                            put("description", "Reads the foreground app, screen title, and accessible UI elements (text, buttons, tabs). This tool returns accessibility text, not a visual image. Only claim live visual access when Screen Share is confirmed active and a recent captured frame has been received. Call when you need current accessible labels or element IDs before interacting, or when the user asks about screen content. Do not use for normal conversation.")
                            put("parameters", JSONObject().apply {
                                put("type", "OBJECT")
                                put("properties", JSONObject())
                            })
                        })

                        // 22+. Extra multilingual voice tools (alarm, timer, calendar, SMS, device status, panels, currency, briefing, export)
                        com.jarvis.assistant.automation.features.FeatureTools.declarations().forEach { put(it) }

                    })
                }))
            })
        }
        val json = setup.toString()
        Log.d(TAG, "Sending BidiSetup payload to Gemini Live with tools")
        return ws.send(json)
    }

    @Synchronized private fun handleIncomingMessage(jsonText: String, epoch: Long, setupStarted: Long) {
        if (!connectionGate.acceptsMessages(epoch) || isManuallyStopped.get()) return
        val started = CoreDiagnostics.start()
        Trace.beginSection("JarvisLiveMessage")
        try {
            val json = JSONObject(jsonText)
            json.optJSONObject("goAway")?.let { goAway ->
                val delayMs = LiveMaintenance.goAwayDelayMillis(goAway.optString("timeLeft"), GeminiConstants.SESSION_RENEWAL_MS)
                if (delayMs >= 0L) startSessionRenewal(epoch, delayMs)
            }

            // Check if server returned an error payload
            if (json.has("error")) {
                val errObj = json.optJSONObject("error")
                val errMsg = errObj?.optString("message", "") ?: json.optString("error", "Unknown error")
                val errCode = errObj?.optInt("code", 0) ?: 0
                Log.e(TAG, "Server returned error: code=$errCode")
                val isApiKey = errMsg.contains("API_KEY_INVALID", ignoreCase = true) ||
                               errMsg.contains("API key not valid", ignoreCase = true) ||
                               errCode == 400 || errCode == 403
                val isQuota = errMsg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                              errMsg.contains("quota", ignoreCase = true) ||
                              errCode == 429
                val cooldown = LiveStreamGuard.retryCooldownMs(errCode, isQuota, null, jsonText)
                if (isApiKey) {
                    retireAndCancel(epoch)
                    listener.onError("Invalid API Key: Google rejected the key. Check Settings.", isFatal = true, errorCode = "API_KEY_INVALID")
                    listener.onConnectionStateChanged("ERROR • INVALID KEY")
                } else if (isQuota || cooldown != null) {
                    // An explicit provider error may arrive without a WebSocket close.
                    // Retire this attempt and use the same non-expeditable cooldown as HTTP errors.
                    if (retireAndCancel(epoch)) {
                        listener.onConnectionStateChanged("COOLDOWN • RETRYING")
                        scheduleReconnect(cooldown ?: 60_000L, providerCooldown = true)
                    }
                } else {
                    listener.onError("Gemini Error ($errCode).", isFatal = false)
                }
                return
            }

            // 0. Server setupComplete handshake acknowledgment
            if (json.has("setupComplete")) {
                Log.i(TAG, "Server acknowledged setup: setupComplete received. Session is now LIVE!")
                acknowledgeReady(epoch, setupStarted)
                return
            }

            // Ensure session is marked ready if server sends content before explicit setupComplete
            if (json.has("serverContent") || json.has("toolCall")) {
                acknowledgeReady(epoch, setupStarted)
            }

            // 1. Top-level toolCall
            val topToolCall = json.optJSONObject("toolCall")
            if (topToolCall != null) {
                turnBoundary.observeContent()
                val functionCalls = topToolCall.optJSONArray("functionCalls")
                if (functionCalls != null) {
                    for (i in 0 until functionCalls.length()) {
                        val call = functionCalls.getJSONObject(i)
                        val name = call.optString("name", "")
                        val id = call.optString("id", "")
                        val args = call.optJSONObject("args") ?: JSONObject()
                        dispatchToolCall(epoch, id, name, args)
                    }
                }
            }

            // 2. serverContent
            val serverContent = json.optJSONObject("serverContent")
            if (serverContent != null) {
                val interrupted = serverContent.optBoolean("interrupted", false)
                if (interrupted) {
                    // A cancelled answer must not finalize the new utterance or requeue obsolete PCM.
                    turnBoundary.interrupt()
                    listener.onInterrupted()
                }
                if (serverContent.has("modelTurn") || serverContent.has("inputTranscription") ||
                    serverContent.has("toolCall")) turnBoundary.observeContent()
                val scToolCall = if (interrupted) null else serverContent.optJSONObject("toolCall")
                if (scToolCall != null) {
                    val functionCalls = scToolCall.optJSONArray("functionCalls")
                    if (functionCalls != null) {
                        for (i in 0 until functionCalls.length()) {
                            val call = functionCalls.getJSONObject(i)
                            val name = call.optString("name", "")
                            val id = call.optString("id", "")
                            val args = call.optJSONObject("args") ?: JSONObject()
                            dispatchToolCall(epoch, id, name, args)
                        }
                    }
                }

                val inputTrans = serverContent.optJSONObject("inputTranscription")
                if (inputTrans != null) {
                    var userText = inputTrans.optString("text", "").trim()
                    if (userText.isEmpty()) {
                        val parts = inputTrans.optJSONArray("parts")
                        if (parts != null) {
                            val sb = StringBuilder()
                            for (p in 0 until parts.length()) {
                                val pObj = parts.optJSONObject(p)
                                sb.append(pObj?.optString("text", "") ?: "")
                            }
                            userText = sb.toString().trim()
                        }
                    }
                    if (userText.isNotBlank()) {
                        listener.onUserTextReceived(userText)
                    }
                }

                var hasOutputTranscriptionText = false
                val outputTrans = serverContent.optJSONObject("outputTranscription")
                if (!interrupted && turnBoundary.acceptsOutput() && outputTrans != null) {
                    var outText = outputTrans.optString("text", "")
                    if (outText.isEmpty()) {
                        val parts = outputTrans.optJSONArray("parts")
                        if (parts != null) {
                            val sb = StringBuilder()
                            for (p in 0 until parts.length()) {
                                val pObj = parts.optJSONObject(p)
                                sb.append(pObj?.optString("text", "") ?: "")
                            }
                            outText = sb.toString()
                        }
                    }
                    if (outText.isNotEmpty()) {
                        hasOutputTranscriptionText = true
                        listener.onAssistantTextReceived(outText)
                    }
                }

                val modelTurn = if (turnBoundary.acceptsOutput()) serverContent.optJSONObject("modelTurn") else null
                if (modelTurn != null) {
                    val parts = modelTurn.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            // Filter out internal thinking/reasoning parts (Gemini 2.5 thinking tokens)
                            val isThought = part.optBoolean("thought", false)
                            if (isThought) {
                                Log.d(TAG, "Suppressed model thought part: ${part.optString("text").take(40)}")
                                continue
                            }
                            val text = part.optString("text", "")
                            val isThinkingLeak = text.startsWith("**") && (
                                    text.contains("thinking", ignoreCase = true) ||
                                    text.contains("crafting", ignoreCase = true) ||
                                    text.contains("formulating", ignoreCase = true) ||
                                    text.contains("acknowledge", ignoreCase = true) ||
                                    text.contains("inquire", ignoreCase = true) ||
                                    text.contains("greeting", ignoreCase = true)
                            )
                            if (text.isNotEmpty() && !isThinkingLeak && !hasOutputTranscriptionText) {
                                listener.onAssistantTextReceived(text)
                            }

                            val inlineData = part.optJSONObject("inlineData")
                            if (inlineData != null) {
                                val base64Data = inlineData.optString("data", "")
                                // PlaybackQueue carries a partial PCM16 sample across packets.
                                // Do not truncate odd-sized network chunks or discard short fragments.
                                LiveStreamGuard.decodePcmChunk(base64Data)?.let(listener::onAudioDataReceived)
                            }
                        }
                    }
                }

                if (turnBoundary.finish(serverContent.optBoolean("turnComplete",false),
                        serverContent.optBoolean("endOfTurn",false))) {
                    Log.d(TAG, "Server signaled final turn boundary")
                    listener.onTurnCompleted()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing incoming server JSON: ${e.message}", e)
        } finally {
            Trace.endSection()
            CoreDiagnostics.finish(CoreDiagnostics.Metric.LIVE_MESSAGE, started)
        }
    }

    /** Finish only the originating attempt; never let an old callback retire a new socket. */
    private fun finishAttempt(epoch: Long): Boolean {
        val wasReady = connectionGate.isReady()
        if (!connectionGate.terminate(epoch)) return false
        closeAudioRoute()
        toolLeases.close(epoch)
        stopTimers()
        webSocket = null
        notifyTransportRetired(wasReady)
        return true
    }

    private fun retireAndCancel(epoch: Long): Boolean {
        val socket = webSocket
        if (!finishAttempt(epoch)) return false
        socket?.cancel()
        return true
    }

    private fun acknowledgeReady(epoch: Long, setupStarted: Long) {
        if (!connectionGate.ready(epoch)) return
        handshakeJob?.cancel()
        handshakeJob = null
        recovery.reset()
        listener.onConnectionStateChanged("LIVE")
        CoreDiagnostics.finish(CoreDiagnostics.Metric.LIVE_SETUP, setupStarted)
        startSessionRenewal(epoch)
    }

    private fun failPendingHandshake(epoch: Long) {
        if (!connectionGate.isPending(epoch)) return
        if (!retireAndCancel(epoch)) return
        listener.onConnectionStateChanged("RECONNECTING...")
        listener.onError("Gemini Live setup did not complete. Retrying automatically.", false, "CONNECTION_ERROR")
        scheduleReconnect()
    }

    private fun armHandshake(epoch: Long) {
        handshakeJob?.cancel()
        handshakeJob = coroutineScope?.launch(Dispatchers.IO) {
            delay(SETUP_TIMEOUT_MS)
            synchronized(this@GeminiLiveWebSocket) {
                if (isActive && !isManuallyStopped.get()) failPendingHandshake(epoch)
            }
        }
    }

    // Check the original epoch and duplicate gate atomically with connection replacement.
    @Synchronized private fun registerToolTicket(epoch: Long, id: String, name: String): String? {
        if (epoch != connectionGate.epoch() || !isSessionReady() || name.isBlank() || !toolCalls.accept(id)) return null
        return toolLeases.register(epoch, id, name)
    }

    private fun dispatchToolCall(epoch: Long, id: String, name: String, args: JSONObject) {
        val ticket = registerToolTicket(epoch, id, name) ?: return
        Log.i(TAG, "Gemini invoked toolCall: $name")
        listener.onToolCall(ticket, name, args)
    }

    @Synchronized fun isToolCallCurrent(callId: String, functionName: String): Boolean =
        isSessionReady() && toolLeases.isCurrent(connectionGate.epoch(), callId, functionName)

    @Synchronized fun sendToolResponse(callId: String, functionName: String, result: JSONObject) {
        if (!isSessionReady()) return
        val socket = webSocket ?: return
        // Consume the local ticket exactly once; translate to the original provider ID only here.
        val providerId = toolLeases.claim(connectionGate.epoch(), callId, functionName) ?: return
        try {
            val msg = JSONObject().apply {
                put("tool_response", JSONObject().apply {
                    put("function_responses", JSONArray().put(JSONObject().apply {
                        put("id", providerId)
                        put("name", functionName)
                        put("response", result)
                    }))
                })
            }
            val sent = socket.send(msg.toString())
            Log.d(TAG, "Tool response queued for $functionName: $sent")
        } catch (e: Exception) {
            Log.e(TAG, "sendToolResponse failed: ${e.message}", e)
        }
    }

    private fun notifyTransportRetired(wasReady: Boolean) {
        if (wasReady) runCatching { listener.onTransportRetired() }
            .onFailure { Log.w(TAG, "Retired audio cleanup callback failed", it) }
    }

    private fun openAudioRoute(epoch: Long) {
        closeAudioRoute()
        if (!microphoneMuted) {
            val route = AudioRoute(epoch)
            pendingPcm.open(route)
            audioRoute = route
        }
    }

    private fun closeAudioRoute() {
        audioRoute = null
        pendingPcm.close()
    }

    @Synchronized internal fun captureAudioRoute(): AudioRoute? = audioRoute

    @Synchronized internal fun setMicrophoneMuted(muted: Boolean) {
        if (microphoneMuted == muted) return
        microphoneMuted = muted
        val epoch = connectionGate.epoch()
        if (muted) closeAudioRoute()
        else if (connectionGate.isPending(epoch) || isSessionReady()) openAudioRoute(epoch)
    }

    @Synchronized internal fun discardPendingAudio() = pendingPcm.discard()

    /**
     * One capture-thread sender; never transfer queued PCM to a different attempt or replay
     * a failed send. The first startup handoff is allowed only for this socket's first epoch.
     */
    @Synchronized internal fun submitAudio(
        route: AudioRoute, pcm: ByteArray, capturedAt: Long,
        startup: List<FreshPcmBuffer.Frame> = emptyList()
    ) {
        if (audioRoute !== route || microphoneMuted || isManuallyStopped.get() ||
            route.epoch != connectionGate.epoch()) return
        val now = SystemClock.elapsedRealtime()
        if (route.epoch == 1L) {
            startup.forEach { pendingPcm.offer(route, it.pcm, it.capturedAt, now) }
        }
        if (connectionGate.isPending(route.epoch)) {
            pendingPcm.offer(route, pcm, capturedAt, now)
            return
        }
        if (!isSessionReady()) return
        val socket = webSocket ?: return
        for (frame in pendingPcm.drain(route, now)) {
            if (!FreshPcmBuffer.isFresh(frame.capturedAt, SystemClock.elapsedRealtime())) continue
            if (!queuePcm(socket, frame.pcm)) return
        }
        if (pcm.isNotEmpty() && FreshPcmBuffer.isFresh(capturedAt, SystemClock.elapsedRealtime())) {
            queuePcm(socket, pcm)
        }
    }

    private fun queuePcm(socket: WebSocket, pcm: ByteArray): Boolean {
        return try {
            val base64Audio = Base64.encodeToString(pcm, Base64.NO_WRAP)
            val json = "{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$base64Audio\"}}}"
            socket.send(json)
        } catch (e: Exception) {
            Log.e(TAG, "Error queueing audio chunk: ${e.javaClass.simpleName}")
            false
        }
    }

    private var mediaChunksSent = 0
    private val lastVideoFrameSentAt = AtomicLong(0L)

    /**
     * Streams real-time screen frames to Gemini Live (BidiGenerateContent).
     */
    @Synchronized fun sendMediaChunk(jpegBytes: ByteArray) {
        if (!isSessionReady() || jpegBytes.isEmpty()) return
        // Gemini Live accepts video as a continuous realtimeInput stream at up to 1 FPS.
        // Enforce the cap here so periodic and post-action frames share one rate limiter.
        val now = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val previous = lastVideoFrameSentAt.get()
            if (now - previous < 1000L) return
            if (lastVideoFrameSentAt.compareAndSet(previous, now)) break
        }
        try {
            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val json = "{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"$base64Image\"}}}"
            val sent = webSocket?.send(json) ?: false
            mediaChunksSent++
            if (mediaChunksSent % 10 == 1) {
                Log.i(TAG, "Sent video frame #$mediaChunksSent to Gemini Live (sent=$sent, size=${jpegBytes.size / 1024} KB)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error sending media chunk: ${e.message}")
        }
    }

    /**
     * In Gemini Live BidiGenerateContent, streaming audio via realtimeInput handles turn-taking
     * natively via server-side neural VAD. Sending empty client_content cancels active generation.
     */
    fun sendAudioStreamEnd() {
        // No-op: server-side VAD handles turn completion smoothly
    }

    /**
     * Sends a text prompt to Gemini Live using the client_content turn protocol.
     */
    @Synchronized fun sendClientContent(text: String) {
        if (!isSessionReady() || text.isBlank()) return
        try {
            val msg = JSONObject().apply {
                put("client_content", JSONObject().apply {
                    put("turns", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().apply {
                            put("text", text)
                        }))
                    }))
                    put("turn_complete", true)
                })
            }
            val sent = webSocket?.send(msg.toString()) == true
            Log.d(TAG, "client_content queued=$sent")
        } catch (e: Exception) {
            Log.e(TAG, "sendClientContent failed: ${e.message}", e)
        }
    }

    @Synchronized private fun startSessionRenewal(epoch: Long, waitMs: Long = GeminiConstants.SESSION_RENEWAL_MS) {
        if (!connectionGate.acceptsMessages(epoch) || isManuallyStopped.get()) return
        val deadline = SystemClock.elapsedRealtime() + waitMs
        // A provider GoAway may shorten the existing deadline, never extend it.
        if (sessionRenewalJob?.isActive == true && sessionRenewalDeadline <= deadline) return
        sessionRenewalJob?.cancel()
        sessionRenewalDeadline = deadline
        sessionRenewalJob = coroutineScope?.launch(Dispatchers.IO) {
            delay(waitMs)
            synchronized(this@GeminiLiveWebSocket) {
                if (isActive && !isManuallyStopped.get() && connectionGate.acceptsMessages(epoch)) {
                    Log.d(TAG, "Live session renewal deadline reached")
                    val socket = webSocket
                    val wasReady = connectionGate.isReady()
                    if (connectionGate.closing(epoch)) {
                        closeAudioRoute()
                        toolLeases.close(epoch)
                        notifyTransportRetired(wasReady)
                        if (socket?.close(1000, "Session renewal") != true && finishAttempt(epoch)) {
                            socket?.cancel()
                            scheduleReconnect()
                        }
                    }
                }
            }
        }
    }

    @Synchronized private fun scheduleReconnect(waitMs: Long = 500L, discoverAlternative: Boolean = false, providerCooldown: Boolean = false) {
        if(isManuallyStopped.get()) return
        reconnectJob?.cancel()
        recovery.clearPending()
        val epoch=connectionGate.epoch()
        val ticket=if(!discoverAlternative && !providerCooldown && waitMs==500L) recovery.arm() else null
        reconnectJob = coroutineScope?.launch(Dispatchers.IO) {
            if(ticket==null) delay(waitMs) else {
                withTimeoutOrNull(ticket.first){ ticket.second.await() }
                if(!recovery.claim(ticket.second)) return@launch
            }
            if (!isActive || isManuallyStopped.get()) return@launch
            val alternate = if (discoverAlternative) discoverLiveAlternative() else null
            synchronized(this@GeminiLiveWebSocket) {
                if (!isActive || isManuallyStopped.get() || !connectionGate.isTerminal(epoch)) return@synchronized
                if (discoverAlternative) {
                    if (alternate == null) {
                        listener.onError("No compatible Live model available.", isFatal = true, errorCode = "SETUP_REJECTED")
                        listener.onConnectionStateChanged("OFFLINE")
                        return@synchronized
                    }
                    activeModel = alternate
                }
                Log.d(TAG, "Attempting auto-reconnect...")
                initiateConnection()
            }
        }
    }

    private fun discoverLiveAlternative(): String? {
        val allowed = listOf(GeminiConstants.MODEL_3_1_FLASH, GeminiConstants.MODEL_3_8_LIVE)
            .filterNot { it in rejectedLiveModels }
        if (allowed.isEmpty()) return null
        val available: Set<String>? = try {
            val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
                .header("x-goog-api-key", apiKey).build()
            client.newBuilder().callTimeout(5, TimeUnit.SECONDS).followRedirects(false)
                .followSslRedirects(false).build().newCall(req).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val json = JSONObject(response.body?.string().orEmpty())
                    if (json.optString("nextPageToken").isNotBlank()) return@use null
                    val models = json.optJSONArray("models") ?: return@use null
                    (0 until models.length()).mapNotNull { i ->
                        val item = models.optJSONObject(i) ?: return@mapNotNull null
                        val methods = item.optJSONArray("supportedGenerationMethods") ?: return@mapNotNull null
                        if ((0 until methods.length()).any { methods.optString(it).equals("bidiGenerateContent", true) }) item.optString("name") else null
                    }.toSet()
                }
        } catch (_: Exception) { null }
        return allowed.firstOrNull { available == null || it in available }
    }

    @Synchronized private fun stopTimers() {
        handshakeJob?.cancel()
        handshakeJob = null
        sessionRenewalJob?.cancel()
        sessionRenewalJob = null
        sessionRenewalDeadline = Long.MAX_VALUE
    }

    @Synchronized fun disconnect() {
        recovery.reset()
        isManuallyStopped.set(true)
        val wasReady = connectionGate.isReady()
        toolLeases.close(connectionGate.epoch())
        connectionGate.invalidate()
        closeAudioRoute()
        notifyTransportRetired(wasReady)
        turnBoundary.reset()
        stopTimers()
        reconnectJob?.cancel()
        reconnectJob = null

        try {
            webSocket?.close(1000, "Client stopped session")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing webSocket: ${e.message}")
        } finally {
            webSocket = null
        }
        listener.onConnectionStateChanged("OFFLINE")
    }
}
