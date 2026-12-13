package com.Lia.assistant.voice

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal object GeminiJsonPolicy {
    fun isSafeEphemeralToken(value: String): Boolean =
        value.length in 1..4_096 && value.all { it.code in 0x21..0x7e }

    fun isSafeToolIdentity(id: String, name: String): Boolean =
        id.length in 1..128 && id.matches(Regex("[A-Za-z0-9_.:-]{1,128}")) &&
            name.length in 1..120 && name.matches(Regex("[A-Za-z0-9_]{1,120}"))

    /** Cheap lexical depth gate before org.json recursively parses model-controlled payloads. */
    fun hasSafeNesting(json: String, maxDepth: Int = 32): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (character in json) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    character == '\\' -> escaped = true
                    character == '"' -> inString = false
                    character.code < 0x20 && character !in charArrayOf('\n', '\r', '\t') -> return false
                }
            } else {
                when (character) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        if (depth > maxDepth) return false
                    }
                    '}', ']' -> {
                        depth--
                        if (depth < 0) return false
                    }
                    else -> if (character.code < 0x20 &&
                        character !in charArrayOf(' ', '\n', '\r', '\t')) return false
                }
            }
        }
        return !inString && !escaped && depth == 0
    }

    /** Iterative bounded JSON inspection; avoids recursive toString() on model-controlled arguments. */
    fun isBoundedJson(root: Any, maxChars: Int = 32 * 1024): Boolean = runCatching {
        val pending = java.util.ArrayDeque<Pair<Any, Int>>()
        pending.addLast(root to 0)
        var nodes = 0
        var chars = 0
        while (pending.isNotEmpty()) {
            val (value, depth) = pending.removeLast()
            if (++nodes > 4_096 || depth > 16) return@runCatching false
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key.length !in 1..120 || key.any {
                                it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
                            }) return@runCatching false
                        chars += key.length
                        if (chars > maxChars) return@runCatching false
                        pending.addLast(value.get(key) to depth + 1)
                    }
                }
                is JSONArray -> {
                    if (value.length() > 4_096) return@runCatching false
                    for (index in 0 until value.length()) {
                        pending.addLast(value.get(index) to depth + 1)
                    }
                }
                is String -> {
                    if (value.length > maxChars || value.any { character ->
                            val type = Character.getType(character.code)
                            (type == Character.CONTROL.toInt() &&
                                character !in charArrayOf('\n', '\r', '\t')) ||
                                character in charArrayOf('\\u061C', '\\u200E', '\\u200F') ||
                                character.code in 0x202A..0x202E || character.code in 0x2066..0x206F
                        }) return@runCatching false
                    chars += value.length
                    if (chars > maxChars) return@runCatching false
                }
                is Number -> {
                    if (!value.toDouble().isFinite()) return@runCatching false
                    chars += value.toString().length
                    if (chars > maxChars) return@runCatching false
                }
                is Boolean -> {
                    chars += 5
                    if (chars > maxChars) return@runCatching false
                }
                JSONObject.NULL -> Unit
                else -> return@runCatching false
            }
        }
        true
    }.getOrDefault(false)
}

class GeminiLiveClient(
    private val listener: Listener,
    private val assistantName: String = com.Lia.assistant.data.AssistantBrand.FULL_NAME
) {

    interface Listener {
        fun onSetupComplete()
        fun onAudioChunk(bytes: ByteArray)
        fun onInputTranscript(text: String)
        fun onOutputTranscript(text: String)
        fun onToolCall(id: String, name: String, args: JSONObject)
        fun onTurnComplete()
        fun onInterrupted()
        fun onError(message: String)
        fun onClosed()
    }

    companion object {
        const val MODEL = "models/gemini-3.1-flash-live-preview"
        const val BASE_WS_URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val MAX_AUDIO_FRAME_BYTES = 64 * 1024
        private const val MAX_OUTBOUND_QUEUE_BYTES = 2L * 1024L * 1024L
        private const val MAX_TOOL_RESPONSE_CHARS = 32 * 1024
        private const val MAX_SERVER_MESSAGE_CHARS = 1_000_000
        private const val MAX_AUDIO_RESPONSE_BYTES = 512 * 1024
        private const val MAX_AUDIO_RESPONSE_BASE64_CHARS = 700 * 1024
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        // Gemini Live uses an ephemeral credential in the WebSocket URL; never follow redirects.
        .followRedirects(false)
        .followSslRedirects(false)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val deduplicator = ToolCallDeduplicator(maxSize = 100)
    private val isConnected = AtomicBoolean(false)
    private val connectionGeneration = AtomicLong(0)

    private fun isCurrent(ws: WebSocket, generation: Long): Boolean =
        connectionGeneration.get() == generation && webSocket === ws

    /** A UI/feature callback must never crash OkHttp's WebSocket dispatch thread. */
    private inline fun notifyListener(label: String, callback: () -> Unit) {
        runCatching(callback).onFailure { error ->
            android.util.Log.e("GeminiLiveClient", "Listener callback failed: $label", error)
        }
    }

    fun isLive(): Boolean = isConnected.get()

    fun connect(ephemeralToken: String, systemInstruction: String) {
        disconnect()
        val generation = connectionGeneration.get()
        deduplicator.clear()

        if (!GeminiJsonPolicy.isSafeEphemeralToken(ephemeralToken) || systemInstruction.length > 20_000) {
            notifyListener("error") { listener.onError("Gemini Live session credentials or instructions are invalid.") }
            return
        }
        // Ephemeral tokens may contain reserved URL characters (for example, '/');
        // encode them as a query value rather than interpolating raw token text.
        val encodedToken = java.net.URLEncoder.encode(ephemeralToken, Charsets.UTF_8.name())
        val url = "$BASE_WS_URL?access_token=$encodedToken"
        val request = Request.Builder()
            .url(url)
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrent(webSocket, generation)) {
                    webSocket.cancel()
                    return
                }
                isConnected.set(true)
                sendSetupMessage(webSocket, systemInstruction)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (isCurrent(webSocket, generation)) handleServerMessage(text, webSocket, generation)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!isCurrent(webSocket, generation)) return
                if (bytes.size > MAX_SERVER_MESSAGE_CHARS * 4) {
                    failConnection(webSocket, "Gemini Live returned an oversized binary message.")
                    return
                }
                handleServerMessage(bytes.utf8(), webSocket, generation)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrent(webSocket, generation)) return
                isConnected.set(false)
                // OkHttp failures may include the full WebSocket URL, which contains
                // the short-lived access token. Never surface or log that exception text.
                notifyListener("error") {
                    listener.onError("Gemini Live connection failed. Check the network and try again.")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (isCurrent(webSocket, generation)) isConnected.set(false)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrent(webSocket, generation)) return
                isConnected.set(false)
                notifyListener("closed") { listener.onClosed() }
            }
        })
    }

    private fun sendSetupMessage(ws: WebSocket, systemInstruction: String) {
        val root = JSONObject()
        val setup = JSONObject()

        setup.put("model", MODEL)

        val generationConfig = JSONObject()
        val modalities = JSONArray()
        // Gemini handles reasoning/transcription only; spoken output uses Shraddha's separate TTS engine.
        modalities.put("TEXT")
        generationConfig.put("responseModalities", modalities)
        setup.put("generationConfig", generationConfig)

        val sysInstructionObj = JSONObject()
        val parts = JSONArray()
        val partObj = JSONObject()
        partObj.put("text", systemInstruction)
        parts.put(partObj)
        sysInstructionObj.put("parts", parts)
        setup.put("systemInstruction", sysInstructionObj)

        setup.put("inputAudioTranscription", JSONObject())
        setup.put("outputAudioTranscription", JSONObject())

        val tools = JSONArray()
        val toolObj = JSONObject()
        toolObj.put("functionDeclarations", LiaToolCatalog.declarations(assistantName))
        tools.put(toolObj)
        setup.put("tools", tools)

        root.put("setup", setup)
        ws.send(root.toString())
    }

    fun sendAudio(pcmBytes: ByteArray) {
        val ws = webSocket ?: return
        if (!isConnected.get() || pcmBytes.isEmpty()) return
        if (pcmBytes.size > MAX_AUDIO_FRAME_BYTES || pcmBytes.size % 2 != 0) {
            failConnection(ws, "Microphone produced an invalid PCM frame; reconnecting safely.")
            return
        }

        val base64Audio = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val root = JSONObject()
        val realtimeInput = JSONObject()
        val audio = JSONObject()
        audio.put("mimeType", "audio/pcm;rate=16000")
        audio.put("data", base64Audio)
        realtimeInput.put("audio", audio)
        root.put("realtimeInput", realtimeInput)
        sendBounded(ws, root.toString(), MAX_AUDIO_FRAME_BYTES * 2)
    }

    /** Injects fresh camera context into the current voice conversation without sending a camera frame. */
    fun sendText(text: String) {
        val ws = webSocket ?: return
        val clean = text.trim().take(3000)
        if (!isConnected.get() || clean.isBlank()) return
        val part = JSONObject().put("text", clean)
        val parts = JSONArray().put(part)
        val turn = JSONObject().put("role", "user").put("parts", parts)
        val clientContent = JSONObject().put("turns", JSONArray().put(turn)).put("turnComplete", true)
        sendBounded(ws, JSONObject().put("clientContent", clientContent).toString(), 8 * 1024)
    }

    fun sendToolResponse(id: String, name: String, resultJson: JSONObject) {
        val ws = webSocket ?: return
        if (!isConnected.get()) return

        if (!GeminiJsonPolicy.isSafeToolIdentity(id, name)) return
        val safeResponse = if (GeminiJsonPolicy.isBoundedJson(resultJson, MAX_TOOL_RESPONSE_CHARS)) {
            resultJson
        } else {
            JSONObject().put("status", "error").put("message", "Tool response exceeded the safe size limit.")
        }
        val root = JSONObject()
        val toolResponse = JSONObject()
        val functionResponses = JSONArray()
        val singleResponse = JSONObject()
        singleResponse.put("id", id)
        singleResponse.put("name", name)
        singleResponse.put("response", safeResponse)
        functionResponses.put(singleResponse)
        toolResponse.put("functionResponses", functionResponses)
        root.put("toolResponse", toolResponse)

        sendBounded(ws, root.toString(), MAX_TOOL_RESPONSE_CHARS + 2 * 1024)
    }

    private fun sendBounded(ws: WebSocket, payload: String, maxChars: Int): Boolean {
        if (!isConnected.get()) return false
        if (payload.length > maxChars || ws.queueSize() > MAX_OUTBOUND_QUEUE_BYTES) {
            failConnection(ws, "Gemini Live upload queue exceeded its safety limit; reconnecting.")
            return false
        }
        if (!ws.send(payload)) {
            failConnection(ws, "Gemini Live could not queue an outbound frame; reconnecting.")
            return false
        }
        return true
    }

    private fun failConnection(ws: WebSocket, reason: String) {
        if (isConnected.compareAndSet(true, false)) {
            notifyListener("error") { listener.onError(reason) }
            ws.close(1013, "Client upload backpressure")
        }
    }

    private fun handleServerMessage(message: String, source: WebSocket, generation: Long) {
        if (!isCurrent(source, generation)) return
        if (message.length > MAX_SERVER_MESSAGE_CHARS || !GeminiJsonPolicy.hasSafeNesting(message)) {
            failConnection(source, "Gemini Live returned an oversized or deeply nested message; reconnecting safely.")
            return
        }
        try {
            val json = JSONObject(message)

            // 1. Setup complete
            if (json.has("setupComplete")) {
                notifyListener("setup complete") { listener.onSetupComplete() }
                return
            }

            // 2. Silently ignore control signals
            if (json.has("sessionResumptionUpdate") || json.has("goAway")) {
                return
            }

            // 3. Tool calls
            if (json.has("toolCall")) {
                val toolCall = json.getJSONObject("toolCall")
                if (toolCall.has("functionCalls")) {
                    val calls = toolCall.getJSONArray("functionCalls")
                    for (i in 0 until calls.length()) {
                        val call = calls.getJSONObject(i)
                        val id = call.optString("id", "")
                        val name = call.optString("name", "")
                        val args = call.optJSONObject("args") ?: JSONObject()

                        if (deduplicator.shouldProcess(id)) {
                            if (!GeminiJsonPolicy.isSafeToolIdentity(id, name)) continue
                            if (!GeminiJsonPolicy.isBoundedJson(args, MAX_TOOL_RESPONSE_CHARS)) {
                                sendToolResponse(
                                    id, name,
                                    JSONObject().put("status", "error")
                                        .put("message", "Tool arguments exceeded the safe structure or size limit.")
                                )
                                continue
                            }
                            notifyListener("tool call") { listener.onToolCall(id, name, args) }
                        }
                    }
                }
            }

            // 4. Server content
            if (json.has("serverContent")) {
                val serverContent = json.getJSONObject("serverContent")

                // Interrupted
                if (serverContent.optBoolean("interrupted", false)) {
                    notifyListener("interrupted") { listener.onInterrupted() }
                }

                // Model turn (audio chunks)
                var textFoundInTurn = false
                if (serverContent.has("modelTurn")) {
                    val modelTurn = serverContent.getJSONObject("modelTurn")
                    if (modelTurn.has("parts")) {
                        val parts = modelTurn.getJSONArray("parts")
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            if (part.has("text")) {
                                val outputText = part.optString("text", "")
                                if (outputText.isNotBlank()) {
                                    notifyListener("output transcript") { listener.onOutputTranscript(outputText) }
                                    textFoundInTurn = true
                                }
                            }
                            if (part.has("inlineData")) {
                                val inlineData = part.getJSONObject("inlineData")
                                val data = inlineData.optString("data", "")
                                if (data.isNotEmpty()) {
                                    if (data.length > MAX_AUDIO_RESPONSE_BASE64_CHARS) {
                                        failConnection(source, "Gemini Live audio chunk exceeded its safety limit.")
                                        return
                                    }
                                    val audioBytes = Base64.decode(data, Base64.NO_WRAP)
                                    if (audioBytes.size !in 2..MAX_AUDIO_RESPONSE_BYTES || audioBytes.size % 2 != 0) {
                                        audioBytes.fill(0)
                                        failConnection(source, "Gemini Live returned an invalid PCM audio chunk.")
                                        return
                                    }
                                    try {
                                        notifyListener("audio chunk") { listener.onAudioChunk(audioBytes) }
                                    } finally {
                                        // VoiceSessionManager transfers the chunk synchronously into AudioTrack.
                                        audioBytes.fill(0)
                                    }
                                }
                            }
                        }
                    }
                }

                // User audio transcription
                if (serverContent.has("inputTranscription")) {
                    val inputTranscription = serverContent.getJSONObject("inputTranscription")
                    val text = inputTranscription.optString("text", "")
                    if (text.isNotBlank()) {
                        notifyListener("input transcript") { listener.onInputTranscript(text) }
                    }
                }

                // Model output audio transcription
                if (!textFoundInTurn && serverContent.has("outputTranscription")) {
                    val outputTranscription = serverContent.getJSONObject("outputTranscription")
                    val text = outputTranscription.optString("text", "")
                    if (text.isNotBlank()) notifyListener("output transcription") { listener.onOutputTranscript(text) }
                }

                // Turn complete
                if (serverContent.optBoolean("turnComplete", false)) {
                    notifyListener("turn complete") { listener.onTurnComplete() }
                }
            }
        } catch (_: Exception) {
            // Silently swallow parse errors without leaking raw payload
        }
    }

    fun disconnect() {
        connectionGeneration.incrementAndGet()
        isConnected.set(false)
        // A close handshake can leave a stale authenticated socket alive while the
        // peer is unreachable. Disconnect is used for stop/reconnect, so cancel it now.
        try {
            webSocket?.cancel()
        } catch (_: Exception) {}
        webSocket = null
        deduplicator.clear()
    }
}
