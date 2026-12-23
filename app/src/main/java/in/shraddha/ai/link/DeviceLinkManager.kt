package `in`.shraddha.ai.link

import `in`.shraddha.ai.operator.UniversalCommandProtocol
import `in`.shraddha.ai.operator.UniversalCommandActionMapping
import `in`.shraddha.ai.future.WellbeingCheckInPolicy
import `in`.shraddha.ai.future.WellbeingCheckInStore
import `in`.shraddha.ai.future.WellbeingSettingsProposalHandoff
import `in`.shraddha.ai.future.ProactiveReturnConsent

import android.content.Context
import com.Lia.assistant.data.BoundedHttpResponse
import com.Lia.assistant.data.VoiceGatewaySettings
import android.util.Base64
import android.os.Handler
import android.net.Uri
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

internal fun normalizeRelayBaseUrl(raw: String): String {
    val input = raw.trim()
    require(input.length in 10..500 && input.none {
        it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
            Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
    }) { "Relay URL is invalid." }
    val uri = java.net.URI(input)
    val host = uri.host ?: throw IllegalArgumentException("Relay URL hostname is invalid.")
    require(uri.scheme.equals("https", ignoreCase = true) && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && (uri.path.isNullOrBlank() || uri.path == "/") &&
        (uri.port == -1 || uri.port in 1..65535)
    ) { "Relay URL must be an HTTPS origin without credentials, paths, query or fragments." }
    val expectedAuthority = host + if (uri.port == -1) "" else ":${uri.port}"
    require(uri.rawAuthority.equals(expectedAuthority, ignoreCase = true)) {
        "Relay URL authority is ambiguous or contains an empty/noncanonical port."
    }
    val normalizedHost = if (host.startsWith("[") && host.endsWith("]")) host.lowercase()
        else java.net.IDN.toASCII(host, java.net.IDN.USE_STD3_ASCII_RULES).lowercase()
    return "https://$normalizedHost" + if (uri.port == -1) "" else ":${uri.port}"
}

private fun sanitizeVisionText(value: String, maxLength: Int): String =
    value.filterNot { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() && character !in charArrayOf('\n', '\r', '\t')) ||
            (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
    }.take(maxLength).trim()

/** Authenticated relay client. Deploy behind HTTPS/WSS; never use an untrusted relay. */
object DeviceLinkManager {
    // Keep the long-lived WebSocket separate from bounded REST calls.
    private val client = OkHttpClient.Builder()
        // Paired-device and vision requests carry session credentials; reject cross-origin redirects.
        .followRedirects(false)
        .followSslRedirects(false)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    private val requestClient = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    // Bound Visual Lens calls: a stalled HTTP response must not keep the camera analysis gate locked for OkHttp's default 10-minute read timeout.
    private val visionClient = buildVisionHttpClient(client)
    private val activeAiCalls = ConcurrentHashMap.newKeySet<Call>()
    private val aiCallLock = Any()
    private fun onlineAiAllowed(): Boolean = appContext?.let { `in`.shraddha.ai.future.OnlineAiConsent.isAllowed(it) } == true
    private fun rejectIfOnlineAiDisabled(done: (Result<String>) -> Unit): Boolean {
        if (onlineAiAllowed()) return false
        done(Result.failure(IllegalStateException("Online AI permission is off. Enable it in Settings before sending data to a cloud AI provider.")))
        return true
    }
    fun cancelAiRequests() {
        synchronized(aiCallLock) {
            activeAiCalls.toList().forEach { call -> runCatching { call.cancel() } }
            activeAiCalls.clear()
        }
    }

    /** Consent persistence and request cancellation share the enqueue lock to close revocation races. */
    fun updateOnlineAiConsent(context: Context, enabled: Boolean): Boolean = synchronized(aiCallLock) {
        val saved = `in`.shraddha.ai.future.OnlineAiConsent.setAllowed(context.applicationContext, enabled)
        if (saved && !enabled) {
            activeAiCalls.toList().forEach { call -> runCatching { call.cancel() } }
            activeAiCalls.clear()
        }
        saved
    }

    /** Consent is rechecked under the same lock used by cancellation immediately before enqueue. */
    private fun enqueueOnlineAiCall(
        call: Call,
        done: (Result<String>) -> Unit,
        onCall: ((Call) -> Unit)? = null,
        parse: (Response, String) -> Result<String>
    ) {
        synchronized(aiCallLock) {
            if (!onlineAiAllowed()) {
                done(Result.failure(IllegalStateException("Online AI permission is off. Cloud request was blocked before sending.")))
                return
            }
            activeAiCalls.add(call)
            onCall?.invoke(call)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: java.io.IOException) {
                    synchronized(aiCallLock) { activeAiCalls.remove(call) }
                    done(Result.failure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    val parsed = response.use { received ->
                        runCatching {
                            val raw = BoundedHttpResponse.read(received.body, 2 * 1024 * 1024)
                            parse(received, raw)
                        }.getOrElse { Result.failure(it) }
                    }
                    synchronized(aiCallLock) {
                        activeAiCalls.remove(call)
                        if (!onlineAiAllowed()) {
                            done(Result.failure(IllegalStateException("Online AI permission was revoked while the request was running. The response was discarded.")))
                        } else {
                            done(parsed)
                        }
                    }
                }
            })
        }
    }
    private val reconnectHandler = Handler(Looper.getMainLooper())
    @Volatile private var appContext: Context? = null
    @Volatile private var lastBaseUrl: String? = null
    @Volatile private var lastPair: PairResult? = null
    @Volatile private var reconnectAttempts = 0
    @Volatile private var reconnectPending = false

    @Volatile private var socket: WebSocket? = null
    @Volatile var sessionId: String? = null; private set
    @Volatile var deviceId: String? = null; private set
    @Volatile private var deviceToken: String? = null
    data class IceServerConfig(val urls: List<String>, val username: String? = null, val credential: String? = null)
    private val directStunFallback = listOf(IceServerConfig(listOf("stun:stun.l.google.com:19302")))
    @Volatile private var cachedIceServers: List<IceServerConfig> = directStunFallback
    @Volatile private var iceServersExpiresAtSeconds: Long = 0L
    @Volatile var turnRelayAvailable: Boolean = false
        private set
    fun currentIceServers(): List<IceServerConfig> =
        if (iceServersExpiresAtSeconds > 0L && iceServersExpiresAtSeconds <= System.currentTimeMillis() / 1000L + 15L) directStunFallback
        else cachedIceServers
    @Volatile var onStatus: ((String) -> Unit)? = null
    @Volatile var onRemoteAction: ((String, JSONObject) -> Unit)? = null
    @Volatile var onRemoteActionWithId: ((String, String, JSONObject) -> Unit)? = null
    @Volatile var onScreenFrame: ((String, ByteArray) -> Unit)? = null
    @Volatile var onCameraFrame: ((String, ByteArray) -> Unit)? = null
    @Volatile var onPeerMessage: ((JSONObject) -> Unit)? = null
    // Dedicated listener avoids clobbering the legacy Device Center message callback.
    @Volatile var onTranslationResponse: ((JSONObject) -> Unit)? = null
    @Volatile var onLibraryStatusResponse: ((JSONObject) -> Unit)? = null
    @Volatile var onProactiveReturn: ((String, String) -> Unit)? = null
    @Volatile var onFileTransferMessage: ((JSONObject) -> Unit)? = null
    @Volatile var onVoiceCallSignal: ((String, String, JSONObject) -> Unit)? = null
    @Volatile var onRemoteActionResult: ((String, String, String) -> Unit)? = null
    @Volatile var onRemoteActionEvidenceResultWithId: ((String, String, String, Boolean, String, RemoteActionEvidenceContract.Evidence?) -> Unit)? = null
    @Volatile var onRemoteActionResultWithId: ((String, String, String, Boolean, String) -> Unit)? = null

    @Volatile var onE2EVerification: ((String, String) -> Unit)? = null
    // Rotate the ephemeral identity whenever the relay transport ends so a
    // reconnect cannot recreate the prior AES key while frame replay windows reset.
    @Volatile private var e2eCrypto: DeviceE2ECrypto = DeviceE2ECrypto.create()
    private data class PeerKeyState(val key: ByteArray, val fingerprint: String, @Volatile var localConfirmed: Boolean = false, @Volatile var remoteConfirmed: Boolean = false)
    private val peerKeys = ConcurrentHashMap<String, PeerKeyState>()
    // Persist replay claims before dispatch; duplicates remain blocked across app restarts.
    private val remoteActionReplayGuard = RemoteActionReplayGuard()
    data class RemoteActionResult(val peerId: String, val actionId: String, val actionKind: String, val ok: Boolean, val result: String, val outcome: String = "", val automaticRetry: Boolean = false, val evidence: RemoteActionEvidenceContract.Evidence? = null)
    private class PendingRemoteAction(val peerId: String, val actionKind: String) {
        val completed = CountDownLatch(1)
        @Volatile var result: RemoteActionResult? = null
    }
    private val pendingRemoteActions = ConcurrentHashMap<String, PendingRemoteAction>()
    private data class PendingTranslation(val peerId: String, val createdAt: Long, val source: String, val target: String)
    private val pendingTranslations = ConcurrentHashMap<String, PendingTranslation>()
    private data class PendingLibraryStatus(val peerId: String, val createdAt: Long)
    private val pendingLibraryStatus = ConcurrentHashMap<String, PendingLibraryStatus>()

    data class PairedDeviceSnapshot(val id: String, val name: String, val online: Boolean, val platform: String)
    private val pairedDeviceSnapshots = ConcurrentHashMap<String, PairedDeviceSnapshot>()
    private val lastPresenceBroadcastAt = ConcurrentHashMap<String, AtomicLong>()
    fun pairedDevices(): List<PairedDeviceSnapshot> = pairedDeviceSnapshots.values.sortedBy { it.name.lowercase() }

    private val nextVisualFrameSequence = ConcurrentHashMap<String, AtomicLong>()
    private val receivedVisualFrameSequence = mutableMapOf<String, Long>()
    private val receivedVisualFrameLock = Any()


    data class PairResult(val code: String, val sessionId: String, val deviceId: String, val token: String)

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun createSession(context: Context, baseUrl: String, name: String, done: (Result<PairResult>) -> Unit) {
        initialize(context)
        createSession(baseUrl, name, done)
    }

    fun joinSession(context: Context, baseUrl: String, name: String, code: String, done: (Result<PairResult>) -> Unit) {
        initialize(context)
        joinSession(baseUrl, name, code, done)
    }

    fun restore(context: Context, done: (Result<PairResult>) -> Unit) {
        initialize(context)
        val credentials = DeviceCredentialStore(context.applicationContext).loadResult()
            .getOrElse { error ->
                done(Result.failure(IllegalStateException(
                    "Saved device pairing could not be decrypted. The encrypted record was preserved; re-pair only if recovery is not possible. ${error.localizedMessage ?: "Keystore unavailable"}",
                    error
                )))
                return
            }
        if (credentials == null) {
            done(Result.failure(IllegalStateException("No saved device pairing was found on this phone.")))
            return
        }
        val pair = PairResult("", credentials.sessionId, credentials.deviceId, credentials.token)
        saveAndConnect(credentials.baseUrl, pair, done)
    }

    private fun normalizedRelayBaseUrl(raw: String): String = normalizeRelayBaseUrl(raw)

    fun createSession(baseUrl: String, name: String, done: (Result<PairResult>) -> Unit) {
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return }
        post(safeBaseUrl, "/api/device/session", JSONObject().put("deviceName", name)) { result ->
            result.mapCatching { body ->
                PairResult(body.getString("pairingCode"), body.getString("sessionId"), body.getString("deviceId"), body.getString("deviceToken"))
            }.onSuccess { saveAndConnect(safeBaseUrl, it, done) }
                .onFailure { done(Result.failure(it)) }
        }
    }

    fun joinSession(baseUrl: String, name: String, code: String, done: (Result<PairResult>) -> Unit) {
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return }
        post(safeBaseUrl, "/api/device/join", JSONObject().put("deviceName", name).put("pairingCode", code)) { result ->
            result.mapCatching { body ->
                PairResult("", body.getString("sessionId"), body.getString("deviceId"), body.getString("deviceToken"))
            }.onSuccess { saveAndConnect(safeBaseUrl, it, done) }
                .onFailure { done(Result.failure(it)) }
        }
    }

    private fun saveAndConnect(baseUrl: String, pair: PairResult, done: (Result<PairResult>) -> Unit) {
        val app = appContext
        if (app != null) {
            val persisted = runCatching {
                DeviceCredentialStore(app).save(pair.sessionId, pair.deviceId, pair.token, baseUrl)
            }
            if (persisted.isFailure) {
                done(Result.failure(persisted.exceptionOrNull() ?: IllegalStateException("Could not save device credentials securely.")))
                return
            }
        }
        if (sessionId == pair.sessionId && deviceId == pair.deviceId && socket != null) {
            done(Result.success(pair))
            return
        }
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectPending = false
        socket?.close(1000, "Replacing device session connection")
        socket = null
        lastBaseUrl = baseUrl
        lastPair = pair
        sessionId = pair.sessionId
        deviceId = pair.deviceId
        deviceToken = pair.token
        val completionDelivered = AtomicBoolean(false)
        val wsBase = baseUrl.trim().trimEnd('/').replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val url = "$wsBase/ws?sessionId=${pair.sessionId}&deviceId=${pair.deviceId}"
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${pair.token}").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempts = 0
                reconnectPending = false
                onStatus?.invoke("Secure relay connected")
                refreshIceServers(baseUrl, pair)
                if (completionDelivered.compareAndSet(false, true)) done(Result.success(pair))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    if ((msg.optString("type").startsWith("file_transfer_") && msg.optString("type") != "file_transfer_chunk") || msg.optString("type") == "data_share_result" || msg.optString("type") == "connected") onFileTransferMessage?.invoke(msg)
                    when (msg.optString("type")) {
                        "e2e_message" -> {
                            val peerId = msg.optString("fromDeviceId")
                            val kind = msg.optString("messageKind")
                            val state = peerKeys[peerId]
                            if (state == null || !state.localConfirmed || !state.remoteConfirmed) {
                                onStatus?.invoke("Encrypted message blocked: peer fingerprint is not mutually verified.")
                                return
                            }
                            val actionId = msg.optString("actionId")
                            val transferId = msg.optString("transferId")
                            val index = msg.optInt("index", -1)
                            val correlation = when (kind) {
                                "remote_action", "remote_action_result" -> actionId
                                "file_transfer_chunk" -> "$transferId:$index"
                                "clipboard_payload" -> msg.optString("requestId")
                                "data_share_payload" -> msg.optString("requestId") + "|" + msg.optString("category")
                                "task_handoff", "task_handoff_response", "translation_request", "translation_response", "library_status_request", "library_status_response" -> msg.optString("requestId")
                                "voice_call_signal", "voice_call_invite", "voice_call_accept", "voice_call_reject", "voice_call_busy",
                                "voice_call_offer", "voice_call_answer", "voice_call_ice", "voice_call_end" -> msg.optString("requestId")
                                "presence_activity" -> ""
                                "wellbeing_settings_proposal", "remote_workflow_control", "remote_workflow_control_result", "proactive_return" -> msg.optString("requestId")
                                else -> ""
                            }
                            val aad = "$sessionId|$peerId|$deviceId|$kind|$correlation".toByteArray(Charsets.UTF_8)
                            val plain = try {
                                DeviceE2ECrypto.decrypt(state.key, msg.optString("nonce"), msg.optString("ciphertext"), aad)
                            } finally {
                                aad.fill(0)
                            }
                            val payload = try {
                                JSONObject(plain.toString(Charsets.UTF_8))
                            } finally {
                                plain.fill(0)
                            }
                            when (kind) {
                                in setOf("voice_call_invite", "voice_call_accept", "voice_call_reject", "voice_call_busy",
                                    "voice_call_offer", "voice_call_answer", "voice_call_ice", "voice_call_end"), "voice_call_signal" -> {
                                    val callId = payload.optString("callId")
                                    val signalType = payload.optString("signalType")
                                    val createdAt = payload.optLong("createdAt", 0L)
                                    val allowedSignals = setOf(
                                        "voice_call_invite", "voice_call_accept", "voice_call_reject",
                                        "voice_call_busy", "voice_call_offer", "voice_call_answer",
                                        "voice_call_ice", "voice_call_end"
                                    )
                                    if (!callId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
                                        callId != msg.optString("requestId") ||
                                        signalType !in allowedSignals || (kind != "voice_call_signal" && signalType != kind) ||
                                        createdAt <= 0L ||
                                        System.currentTimeMillis() - createdAt !in -60_000L..(if (signalType == "voice_call_invite") 45_000L else 2 * 60 * 60 * 1000L)) {
                                        onStatus?.invoke("Malformed or expired encrypted voice-call signal blocked.")
                                        return
                                    }
                                    val data = payload.optJSONObject("data") ?: JSONObject()
                                    if (data.toString().length > 90_000 ||
                                        (signalType in setOf("voice_call_offer", "voice_call_answer") &&
                                            data.optString("sdp").let { it.isBlank() || it.length > 80_000 }) ||
                                        (signalType == "voice_call_ice" &&
                                            (data.optString("candidate").length > 4096 ||
                                                data.optString("sdpMLineIndex").toIntOrNull()?.let { it !in 0..65535 } != false))) {
                                        onStatus?.invoke("Oversized or malformed encrypted voice-call payload blocked.")
                                        return
                                    }
                                    data.put("_callId", callId).put("callId", callId).put("createdAt", createdAt)
                                    onVoiceCallSignal?.invoke(peerId, signalType, data)
                                }
                                "presence_activity" -> {
                                    val observedAt = payload.optLong("observedAt", 0L)
                                    val now = System.currentTimeMillis()
                                    if (!WellbeingCheckInPolicy.isValidDeviceId(peerId) ||
                                        observedAt <= 0L || observedAt > now + 60_000L ||
                                        observedAt < now - 120_000L) {
                                        onStatus?.invoke("Stale or malformed paired-device activity update blocked.")
                                        return
                                    }
                                    val context = appContext ?: return
                                    val wellbeingStore = WellbeingCheckInStore(context)
                                    // Receiving peer activity is also opt-in; disabled devices do not persist it.
                                    val accepted = wellbeingStore.isActivitySyncEnabled() &&
                                        wellbeingStore.recordPeerActivity(peerId, observedAt)
                                    if (accepted) {
                                        onPeerMessage?.invoke(
                                            JSONObject().put("type", "presence_activity")
                                                .put("fromDeviceId", peerId).put("observedAt", observedAt)
                                        )
                                    }
                                }
                                "proactive_return" -> {
                                    val requestId = msg.optString("requestId")
                                    val createdAt = payload.optLong("createdAt", 0L)
                                    val prompt = payload.optString("prompt").trim()
                                    val now = System.currentTimeMillis()
                                    val context = appContext ?: return
                                    if (!ProactiveReturnConsent.isEnabled(context) ||
                                        !requestId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
                                        createdAt <= 0L || now - createdAt !in -60_000L..15 * 60_000L ||
                                        prompt.isBlank() || prompt.length > 1_200) {
                                        onStatus?.invoke("Proactive return suggestion ignored: consent missing or payload invalid/expired.")
                                        return
                                    }
                                    // Deliver independently of the Device Center screen lifecycle.
                                    onProactiveReturn?.invoke(peerId, prompt)
                                    onPeerMessage?.invoke(
                                        JSONObject().put("type", "proactive_return")
                                            .put("fromDeviceId", peerId)
                                            .put("requestId", requestId)
                                            .put("prompt", prompt)
                                            .put("createdAt", createdAt)
                                    )
                                }
                                "remote_workflow_control_result" -> {
                                    val requestId = msg.opt("requestId") as? String
                                    val createdAt = payload.opt("createdAt")
                                    val command = payload.opt("command") as? String
                                    val status = payload.opt("status") as? String
                                    val controlMessageValue = payload.opt("message") as? String
                                    val controlKeys = mutableSetOf<String>()
                                    val controlKeyIterator = payload.keys()
                                    while (controlKeyIterator.hasNext()) controlKeys += controlKeyIterator.next()
                                    if (requestId == null ||
                                        !requestId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
                                        controlKeys != setOf("command", "status", "message", "createdAt") ||
                                        (createdAt !is Int && createdAt !is Long) ||
                                        (createdAt as Number).toLong() <= 0L ||
                                        System.currentTimeMillis() - (createdAt as Number).toLong() !in -60_000L..120_000L ||
                                        command == null || command !in setOf("pause", "resume", "cancel", "retry") ||
                                        status == null || status !in setOf("accepted", "rejected") ||
                                        controlMessageValue == null || controlMessageValue.length > 240) {
                                        onStatus?.invoke("Malformed or expired Windows workflow-control response blocked.")
                                        return
                                    }
                                    val controlMessage = controlMessageValue
                                    onStatus?.invoke("Windows $command: $status — $controlMessage")
                                    onPeerMessage?.invoke(
                                        JSONObject().put("type", "remote_workflow_control_result")
                                            .put("fromDeviceId", peerId)
                                            .put("requestId", requestId)
                                            .put("command", payload.optString("command"))
                                            .put("status", payload.optString("status"))
                                            .put("message", controlMessage)
                                    )
                                }
                                "wellbeing_settings_proposal" -> {
                                    val requestId = msg.optString("requestId")
                                    val createdAt = payload.optLong("createdAt", 0L)
                                    val proposal = WellbeingSettingsProposalHandoff.Proposal(
                                        sourceDeviceId = peerId,
                                        proposalId = requestId,
                                        primaryNumber = payload.optString("primaryNumber"),
                                        alternateNumber = payload.optString("alternateNumber"),
                                        thresholdHours = payload.optInt("thresholdHours", -1),
                                        quietStartMinutes = payload.optInt("quietStartMinutes", -1),
                                        quietEndMinutes = payload.optInt("quietEndMinutes", -1),
                                        createdAt = createdAt
                                    )
                                    if (!requestId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
                                        !WellbeingSettingsProposalHandoff.offer(proposal)) {
                                        onStatus?.invoke("Invalid or expired wellbeing settings proposal blocked.")
                                        return
                                    }
                                    onPeerMessage?.invoke(
                                        JSONObject().put("type", "wellbeing_settings_proposal")
                                            .put("fromDeviceId", peerId)
                                    )
                                }
                                "remote_action" -> {
                                    if (!payload.has("protocolVersion")) {
                                        onStatus?.invoke("Legacy remote action blocked: shared protocol v1 is required.")
                                        return
                                    }
                                    val actionPayload = run {
                                        val wire = linkedMapOf<String, Any?>()
                                        val wireKeys = payload.keys()
                                        while (wireKeys.hasNext()) {
                                            val key = wireKeys.next()
                                            val value = payload.opt(key)
                                            wire[key] = if (value == JSONObject.NULL) null else value
                                        }
                                        val request = UniversalCommandProtocol.Request.fromWire(wire)
                                        if (request == null || request.commandId != actionId ||
                                            request.idempotencyKey != actionId ||
                                            request.target != "android.accessibility" ||
                                            !request.requiresUserConfirmation) {
                                            onStatus?.invoke("Malformed shared command request blocked.")
                                            return
                                        }
                                        val decodedAction = runCatching { JSONObject(request.payload) }.getOrNull() ?: run {
                                            onStatus?.invoke("Malformed shared command payload blocked.")
                                            return
                                        }
                                        if (!UniversalCommandActionMapping.matchesLegacyKind(
                                                decodedAction.optString("kind"), request.action
                                            )) {
                                            onStatus?.invoke("Shared command action/payload semantic mismatch blocked.")
                                            return
                                        }
                                        decodedAction
                                    }
                                    val actionFields = linkedMapOf<String, Any?>()
                                    val keys = actionPayload.keys()
                                    while (keys.hasNext()) {
                                        val key = keys.next()
                                        val value = actionPayload.opt(key)
                                        actionFields[key] = policyValue(value)
                                    }
                                    val validAction = RemoteActionRequestPolicy.isValid(actionFields)
                                    val replayContext = appContext
                                    val replayClaimed = validAction && actionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) &&
                                        replayContext != null &&
                                        remoteActionReplayGuard.claimPersisted(replayContext, peerId, actionId, state.fingerprint)
                                    if (replayClaimed) {
                                        onRemoteActionWithId?.invoke(peerId, actionId, actionPayload)
                                    } else {
                                        onStatus?.invoke("Duplicate, malformed, or unsupported remote action blocked.")
                                    }
                                }
                                "remote_action_result" -> {
                                    val actionKind = msg.optString("actionKind").trim()
                                    val protocolVersionValue = payload.opt("protocolVersion") as? Number
                                    val commandIdValue = payload.opt("commandId") as? String
                                    val outcomeValue = payload.opt("outcome") as? String
                                    val reasonValue = payload.opt("reason") as? String
                                    val resultValue = payload.opt("result") as? String
                                    val payloadActionKind = payload.opt("action_kind") as? String
                                    val operationValue = payload.opt("operation") as? String
                                    val allowedResultFields = setOf(
                                        "ok", "result", "action_kind", "protocolVersion", "commandId",
                                        "outcome", "reason", "evidence", "operation", "targetEvidence",
                                        "automatic_retry", "record_submitted"
                                    )
                                    var unknownResultField = false
                                    val resultKeyIterator = payload.keys()
                                    while (resultKeyIterator.hasNext()) {
                                        if (resultKeyIterator.next() !in allowedResultFields) {
                                            unknownResultField = true
                                            break
                                        }
                                    }
                                    if (unknownResultField || protocolVersionValue == null ||
                                        (protocolVersionValue !is Int && protocolVersionValue !is Long) ||
                                        protocolVersionValue.toLong() != 1L ||
                                        commandIdValue != actionId || outcomeValue == null ||
                                        reasonValue == null || reasonValue.length > 256 ||
                                        !actionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) ||
                                        actionKind.isBlank() || actionKind.length > 32 ||
                                        payload.opt("ok") !is Boolean || !payload.has("evidence") ||
                                        resultValue == null || resultValue.isBlank() || resultValue.length > 14000 ||
                                        (payload.has("operation") &&
                                            (operationValue == null || !RemoteActionEvidenceContract.isKnownOperation(operationValue))) ||
                                        (actionKind == "akkps_workflow" &&
                                            (operationValue == null || !RemoteActionEvidenceContract.isKnownOperation(operationValue))) ||
                                        (actionKind != "akkps_workflow" && payload.has("operation")) ||
                                        (payload.has("targetEvidence") && payload.opt("targetEvidence") !is JSONObject) ||
                                        (payload.has("automatic_retry") && payload.opt("automatic_retry") !is Boolean) ||
                                        (payload.has("record_submitted") && payload.opt("record_submitted") !is Boolean) ||
                                        !RemoteActionResultPolicy.payloadKindMatches(actionKind, payloadActionKind.orEmpty())) {
                                        onStatus?.invoke("Malformed remote action result blocked.")
                                        return
                                    }
                                    val evidence = if (payload.has("evidence")) {
                                        RemoteActionEvidenceContract.parse(payload, actionId, actionKind)
                                    } else null
                                    val sharedResponse = run {
                                        val rawEvidence = payload.optJSONArray("evidence")
                                        if (payload.has("evidence") && rawEvidence == null) {
                                            onStatus?.invoke("Malformed shared-protocol evidence blocked.")
                                            return
                                        }
                                        val evidenceArray = rawEvidence ?: JSONArray()
                                        if (evidenceArray.length() > 64) {
                                            onStatus?.invoke("Oversized shared-protocol evidence list blocked.")
                                            return
                                        }
                                        val evidenceItems = mutableListOf<Map<String, Any?>>()
                                        val evidenceKeys = setOf(
                                            "source", "observedAtEpochMs", "packageOrOrigin",
                                            "postcondition", "matched"
                                        )
                                        var malformedEvidence = false
                                        for (index in 0 until evidenceArray.length()) {
                                            val item = evidenceArray.optJSONObject(index)
                                            if (item == null) {
                                                malformedEvidence = true
                                                break
                                            }
                                            val itemKeys = mutableSetOf<String>()
                                            val keyIterator = item.keys()
                                            while (keyIterator.hasNext()) itemKeys += keyIterator.next()
                                            val observedAt = item.opt("observedAtEpochMs")
                                            val sourceValue = item.opt("source") as? String
                                            val packageValue = item.opt("packageOrOrigin") as? String
                                            val postconditionValue = item.opt("postcondition") as? String
                                            val matchedValue = item.opt("matched") as? Boolean
                                            if (itemKeys != evidenceKeys ||
                                                sourceValue.isNullOrBlank() || sourceValue.length > 80 ||
                                                (observedAt !is Int && observedAt !is Long) ||
                                                (observedAt as Number).toLong() <= 0L ||
                                                (observedAt as Number).toLong() > System.currentTimeMillis() + 5_000L ||
                                                packageValue.isNullOrBlank() || packageValue.length > 512 ||
                                                postconditionValue.isNullOrBlank() || postconditionValue.length > 256 ||
                                                matchedValue == null) {
                                                malformedEvidence = true
                                                break
                                            }
                                            evidenceItems += mapOf(
                                                "source" to sourceValue,
                                                "observedAtEpochMs" to (observedAt as Number).toLong(),
                                                "packageOrOrigin" to packageValue,
                                                "postcondition" to postconditionValue,
                                                "matched" to matchedValue
                                            )
                                        }
                                        if (malformedEvidence) {
                                            onStatus?.invoke("Malformed shared-protocol evidence item blocked.")
                                            return
                                        }
                                        UniversalCommandProtocol.Response.fromWire(mapOf(
                                            "protocolVersion" to protocolVersionValue.toInt(),
                                            "commandId" to commandIdValue,
                                            "outcome" to outcomeValue,
                                            "reason" to reasonValue,
                                            "evidence" to evidenceItems
                                        ))
                                    }
                                    if (payload.has("protocolVersion") &&
                                        (sharedResponse == null || sharedResponse.commandId != actionId ||
                                            payload.opt("ok") !is Boolean ||
                                            payload.optBoolean("ok") !=
                                                (sharedResponse.outcome == UniversalCommandProtocol.Outcome.VERIFIED) ||
                                            (sharedResponse.outcome == UniversalCommandProtocol.Outcome.VERIFIED &&
                                                !sharedResponse.mayReportSuccess()))) {
                                        onStatus?.invoke("Malformed shared-protocol response blocked.")
                                        return
                                    }
                                    val reportedSuccess = sharedResponse?.mayReportSuccess()
                                        ?: payload.optBoolean("ok", false)
                                    val operation = operationValue.orEmpty()
                                    val evidenceRequired = actionKind == "akkps_workflow" &&
                                        RemoteActionEvidenceContract.requiresTargetEvidence(operation)
                                    val decision = RemoteActionResultPolicy.decide(
                                        reportedSuccess = reportedSuccess,
                                        evidenceRequired = evidenceRequired,
                                        evidenceAccepted = evidence != null,
                                        companionResult = sharedResponse?.reason ?: payload.optString("result"),
                                        reportedOutcome = sharedResponse?.outcome?.name ?: payload.optString("outcome"),
                                    )
                                    val succeeded = decision.success
                                    val resultText = decision.result
                                    pendingRemoteActions[actionId]?.let { pending ->
                                        if (RemoteActionResultPolicy.matches(
                                                pending.peerId, actionId, pending.actionKind,
                                                peerId, actionId, actionKind
                                            )) {
                                            pending.result = RemoteActionResult(
                                                peerId, actionId, actionKind, succeeded, resultText,
                                                decision.outcome, decision.automaticRetry, evidence
                                            )
                                            pending.completed.countDown()
                                        }
                                    }
                                    onRemoteActionResult?.invoke(peerId, actionKind, resultText)
                                    onRemoteActionResultWithId?.invoke(peerId, actionId, actionKind, succeeded, resultText)
                                    onRemoteActionEvidenceResultWithId?.invoke(peerId, actionId, actionKind, succeeded, resultText, evidence)
                                    val forwarded = JSONObject().put("type", "remote_action_result").put("fromDeviceId", peerId)
                                        .put("actionId", actionId).put("actionKind", actionKind)
                                        .put("ok", succeeded).put("result", resultText)
                                    if (operation.isNotBlank()) forwarded.put("operation", operation)
                                    forwarded.put("outcome", decision.outcome)
                                    forwarded.put("automatic_retry", decision.automaticRetry)
                                    if (evidence != null) forwarded.put("targetEvidence", RemoteActionEvidenceContract.toJson(evidence))
                                    onPeerMessage?.invoke(forwarded)
                                }
                                "file_transfer_chunk" -> {
                                    payload.put("type", "file_transfer_chunk").put("fromDeviceId", peerId)
                                        .put("transferId", transferId).put("index", index)
                                    onFileTransferMessage?.invoke(payload)
                                }
                                "clipboard_payload" -> {
                                    payload.put("type", "data_share_payload").put("fromDeviceId", peerId)
                                        .put("category", "clipboard").put("requestId", msg.optString("requestId"))
                                    onPeerMessage?.invoke(payload)
                                }
                                "data_share_payload" -> {
                                    payload.put("type", "data_share_payload").put("fromDeviceId", peerId)
                                        .put("category", msg.optString("category")).put("requestId", msg.optString("requestId"))
                                    onPeerMessage?.invoke(payload)
                                }
                                "task_handoff" -> {
                                    payload.put("type", "task_handoff").put("fromDeviceId", peerId)
                                        .put("fromDeviceName", msg.optString("fromDeviceName"))
                                    onPeerMessage?.invoke(payload)
                                }
                                "task_handoff_response" -> {
                                    payload.put("type", "task_handoff_response").put("fromDeviceId", peerId)
                                        .put("fromDeviceName", msg.optString("fromDeviceName"))
                                        .put("taskId", msg.optString("requestId"))
                                    onPeerMessage?.invoke(payload)
                                }
                                "library_status_response" -> {
                                    val requestId = msg.optString("requestId")
                                    val expected = pendingLibraryStatus[requestId] ?: run {
                                        onStatus?.invoke("Unrequested PC Library status response blocked.")
                                        return
                                    }
                                    val now = System.currentTimeMillis()
                                    val generatedAt = payload.optLong("generatedAt", 0L)
                                    val packs = payload.optJSONArray("packs")
                                    val totalInstalled = payload.optInt("totalInstalled", -1)
                                    val ok = payload.optBoolean("ok", false)
                                    val allowedTopLevel = setOf("schema", "ok", "generatedAt", "totalInstalled", "truncated", "packs", "error")
                                    val keys = mutableSetOf<String>()
                                    val iterator = payload.keys()
                                    while (iterator.hasNext()) keys += iterator.next()
                                    var validPacks = packs != null && packs.length() <= 64
                                    if (validPacks && packs != null) {
                                        for (index in 0 until packs.length()) {
                                            val pack = packs.optJSONObject(index)
                                            if (pack == null) { validPacks = false; break }
                                            val packKeys = mutableSetOf<String>()
                                            val packIterator = pack.keys()
                                            while (packIterator.hasNext()) packKeys += packIterator.next()
                                            if (packKeys != setOf("id", "name", "task", "language", "version", "verified", "status") ||
                                                !pack.optString("id").matches(Regex("[a-z0-9][a-z0-9._-]{1,63}")) ||
                                                pack.optString("name").length !in 1..100 ||
                                                pack.optString("task") !in setOf("asr", "translation", "tts", "llm", "biometric", "unknown") ||
                                                pack.optString("language") !in setOf("hi", "en", "mr", "sa", "pav", "unknown") ||
                                                pack.optString("version").length > 64 ||
                                                pack.opt("verified") !is Boolean ||
                                                pack.optString("status") !in setOf("verified", "integrity_failed")) {
                                                validPacks = false
                                                break
                                            }
                                        }
                                    }
                                    val valid = expected.peerId == peerId &&
                                        now - expected.createdAt in 0..120_000L &&
                                        payload.optString("schema") == "shraddha-library-status-response/v1" &&
                                        keys.all { it in allowedTopLevel } &&
                                        generatedAt > 0L && now - generatedAt in -60_000L..120_000L &&
                                        totalInstalled in 0..100_000 &&
                                        payload.opt("truncated") is Boolean && validPacks &&
                                        (if (ok) !payload.has("error") else payload.optString("error").length in 1..240)
                                    if (!valid) {
                                        onStatus?.invoke("Malformed, expired or mismatched PC Library status response blocked.")
                                        return
                                    }
                                    if (!pendingLibraryStatus.remove(requestId, expected)) return
                                    payload.put("type", "library_status_response")
                                        .put("fromDeviceId", peerId)
                                        .put("requestId", requestId)
                                    onLibraryStatusResponse?.invoke(payload)
                                }
                                "translation_response" -> {
                                    val requestId = msg.optString("requestId")
                                    val expected = pendingTranslations[requestId]
                                    val ok = payload.optBoolean("ok", false)
                                    val validPayload = TranslationResponsePolicy.isValid(
                                        requestId = requestId,
                                        peerId = peerId,
                                        nowMillis = System.currentTimeMillis(),
                                        expected = expected?.let {
                                            TranslationResponsePolicy.Expected(it.peerId, it.createdAt, it.source, it.target)
                                        },
                                        responseSource = payload.optString("sourceLanguage"),
                                        responseTarget = payload.optString("targetLanguage"),
                                        ok = ok,
                                        translation = payload.optString("translation"),
                                        error = payload.optString("error")
                                    )
                                    if (!validPayload) {
                                        onStatus?.invoke("Unmatched or malformed offline translation response blocked.")
                                        return
                                    }
                                    // Keep the request pending until the UI consumer accepts it.
                                    // Removing it here made every downstream consumer reject the
                                    // same response as already consumed.
                                    payload.put("type", "translation_response").put("fromDeviceId", peerId)
                                        .put("fromDeviceName", msg.optString("fromDeviceName"))
                                        .put("requestId", requestId)
                                    val translationConsumer = onTranslationResponse
                                    if (translationConsumer != null) translationConsumer.invoke(payload)
                                    else onPeerMessage?.invoke(payload)
                                }
                                else -> onStatus?.invoke("Unsupported encrypted peer message blocked.")
                            }
                        }

                        "e2e_key_offer" -> {
                            val peerId = msg.optString("fromDeviceId")
                            val derived = e2eCrypto.derivePeerKey(msg.optString("publicKey"), sessionId.orEmpty(), deviceId.orEmpty(), peerId)
                            peerKeys.put(peerId, PeerKeyState(derived.first, derived.second))?.key?.fill(0)
                            clearVisualFrameState(peerId)
                            onE2EVerification?.invoke(peerId, derived.second)
                        }
                        "e2e_key_confirm" -> {
                            val peerId = msg.optString("fromDeviceId")
                            val state = peerKeys[peerId]
                            if (state != null && state.fingerprint == msg.optString("fingerprint")) {
                                state.remoteConfirmed = true
                                onStatus?.invoke("Peer fingerprint confirmed: " + peerId)
                            } else onStatus?.invoke("E2E fingerprint mismatch. Do not trust this peer.")
                        }


                        "connected" -> {
                            val peers = msg.optJSONArray("devices")
                            pairedDeviceSnapshots.clear()
                            for (i in 0 until (peers?.length() ?: 0)) {
                                val peer = peers?.optJSONObject(i) ?: continue
                                val peerId = peer.optString("id").trim()
                                if (peerId.isNotBlank() && peerId != deviceId) {
                                    pairedDeviceSnapshots[peerId] = PairedDeviceSnapshot(
                                        peerId, peer.optString("name", "Paired device").take(80),
                                        peer.optBoolean("online", true), peer.optString("platform", peer.optString("os", "unknown")).take(40)
                                    )
                                    sendE2EKeyOffer(peerId)
                                }
                            }
                            onStatus?.invoke("Connected • " + (peers?.length() ?: 0) + " paired device(s)")
                            onPeerMessage?.invoke(msg)
                        }
                        "device_revoked" -> {
                            val revokedId = msg.optString("deviceId")
                            peerKeys.remove(revokedId)?.key?.fill(0)
                            pairedDeviceSnapshots.remove(revokedId)
                            lastPresenceBroadcastAt.remove(revokedId)
                            appContext?.let { runCatching { WellbeingCheckInStore(it).removePeerActivity(revokedId) } }
                            clearVisualFrameState(revokedId)
                            if (revokedId.isNotBlank() && revokedId == deviceId) {
                                appContext?.let { runCatching { DeviceCredentialStore(it).clear() } }
                                onStatus?.invoke("This phone's device pairing was revoked by the relay.")
                                disconnect(clearSavedCredentials = false)
                                return
                            }
                            onPeerMessage?.invoke(msg)
                        }
                        "peer_status" -> {
                            val peerId = msg.optString("deviceId")
                            if (peerId.isNotBlank() && peerId != deviceId) {
                                val previous = pairedDeviceSnapshots[peerId]
                                pairedDeviceSnapshots[peerId] = PairedDeviceSnapshot(
                                    peerId, msg.optString("name", previous?.name ?: "Paired device").take(80),
                                    msg.optBoolean("online"), msg.optString("platform", previous?.platform ?: "unknown").take(40)
                                )
                            }
                            if (msg.optBoolean("online") && peerId.isNotBlank() && peerId != deviceId) {
                                sendE2EKeyOffer(peerId)
                            } else if (peerId.isNotBlank() && peerId != deviceId) {
                                // A disconnect is a key-lifecycle boundary. Do not retain a stale
                                // peer key or replay window for a future reconnect.
                                peerKeys.remove(peerId)?.key?.fill(0)
                                clearVisualFrameState(peerId)
                            }
                            onStatus?.invoke("${msg.optString("name", "Device")}: ${if (msg.optBoolean("online")) "online" else "offline"}")
                            onPeerMessage?.invoke(msg)
                        }
                        "control_mode" -> onPeerMessage?.invoke(msg)
                        "remote_action" -> onStatus?.invoke("Blocked plaintext remote action. End-to-end encryption is mandatory.")
                        "remote_action_result" -> onStatus?.invoke("Blocked plaintext remote action result. End-to-end encryption is mandatory.")
                        "file_transfer_chunk" -> onStatus?.invoke("Blocked plaintext file chunk. End-to-end encryption is mandatory.")
                        else -> onPeerMessage?.invoke(msg)
                    }
                } catch (_: Exception) { onStatus?.invoke("Received an unreadable relay message") }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val envelope = DeviceFrameValidation.decodeFromRelay(bytes.toByteArray()) ?: run {
                    onStatus?.invoke("Rejected malformed encrypted visual frame.")
                    return
                }
                val state = peerKeys[envelope.sourceDeviceId]
                if (state == null || !state.localConfirmed || !state.remoteConfirmed) {
                    onStatus?.invoke("Visual frame blocked: peer fingerprint is not mutually verified.")
                    return
                }
                val localSession = sessionId ?: return
                val localDevice = deviceId ?: return
                val sequenceKey = envelope.sourceDeviceId + ":" + envelope.frameType
                val jpeg = try {
                    val aad = DeviceE2ECrypto.visualFrameAad(localSession, envelope.sourceDeviceId, localDevice, envelope.frameType, envelope.sequence)
                    synchronized(receivedVisualFrameLock) {
                        if (envelope.sequence <= (receivedVisualFrameSequence[sequenceKey] ?: 0L)) return
                        val plain = DeviceE2ECrypto.decrypt(
                            state.key,
                            java.util.Base64.getEncoder().withoutPadding().encodeToString(envelope.nonce),
                            java.util.Base64.getEncoder().withoutPadding().encodeToString(envelope.ciphertext),
                            aad
                        )
                        if (!DeviceFrameValidation.isValidJpeg(plain)) {
                            plain.fill(0)
                            onStatus?.invoke("Rejected decrypted visual data that is not a bounded JPEG.")
                            return
                        }
                        receivedVisualFrameSequence[sequenceKey] = envelope.sequence
                        plain
                    }
                } catch (_: Exception) {
                    onStatus?.invoke("Visual frame authentication failed; encrypted frame discarded.")
                    return
                }
                if (envelope.frameType == 2) onCameraFrame?.invoke(envelope.sourceDeviceId, jpeg)
                else onScreenFrame?.invoke(envelope.sourceDeviceId, jpeg)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val wasCurrentConnection = socket === webSocket
                if (wasCurrentConnection) {
                    socket = null
                    clearAllPeerE2EState()
                    onStatus?.invoke("Relay error: ${t.message ?: "connection failed"}")
                    scheduleReconnect(baseUrl, pair)
                }
                if (completionDelivered.compareAndSet(false, true)) done(Result.failure(t))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val wasCurrentConnection = socket === webSocket
                if (wasCurrentConnection) {
                    socket = null
                    clearAllPeerE2EState()
                    onStatus?.invoke("Disconnected: $reason")
                    // A normal close can still be an unexpected relay/network disconnect.
                    // Explicit user disconnect clears sessionId first, so this guard is safe.
                    if (sessionId == pair.sessionId) scheduleReconnect(baseUrl, pair)
                }
            }
        })
    }

    private fun scheduleReconnect(baseUrl: String, pair: PairResult) {
        if (sessionId != pair.sessionId || reconnectPending) return
        reconnectPending = true
        val delaySeconds = CompanionReconnectPolicy.delaySeconds(reconnectAttempts)
        reconnectAttempts = CompanionReconnectPolicy.nextAttempt(reconnectAttempts)
        onStatus?.invoke("Reconnecting securely in ${delaySeconds}s…")
        reconnectHandler.postDelayed({
            reconnectPending = false
            if (sessionId == pair.sessionId && lastPair?.deviceId == pair.deviceId) {
                onStatus?.invoke("Restoring paired device connection…")
                saveAndConnect(baseUrl, pair) { result -> if (result.isFailure) onStatus?.invoke("Reconnect attempt failed; retry scheduled") }
            }
        }, delaySeconds * 1000L)
    }
    private fun post(base: String, path: String, body: JSONObject, callback: (Result<JSONObject>) -> Unit) {
        val url = base.trim().trimEnd('/') + path
        val request = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType())).build()
        requestClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) { callback(Result.failure(e)) }
            override fun onResponse(call: Call, response: Response) {
                response.use { val raw = it.body?.string().orEmpty(); if (!it.isSuccessful) callback(Result.failure(IllegalStateException(runCatching { JSONObject(raw).optString("error", "HTTP ${it.code}") }.getOrDefault("HTTP ${it.code}")))) else callback(runCatching { JSONObject(raw) }) }
            }
        })
    }

    private fun refreshIceServers(baseUrl: String, pair: PairResult) {
        val safeBase = runCatching { normalizedRelayBaseUrl(baseUrl) }.getOrNull() ?: return
        val url = "$safeBase/api/device/ice-servers?sessionId=${Uri.encode(pair.sessionId)}&deviceId=${Uri.encode(pair.deviceId)}"
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${pair.token}").get().build()
        requestClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, error: java.io.IOException) = Unit
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) return
                    val raw = it.body?.string().orEmpty()
                    val parsed = runCatching { JSONObject(raw) }.getOrNull() ?: return
                    val array = parsed.optJSONArray("iceServers") ?: return
                    if (array.length() !in 1..9) return
                    val servers = mutableListOf<IceServerConfig>()
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val rawUrls = item.opt("urls")
                        val urls = when (rawUrls) {
                            is String -> listOf(rawUrls)
                            is JSONArray -> (0 until rawUrls.length()).mapNotNull { rawUrls.optString(it).takeIf(String::isNotBlank) }
                            else -> emptyList()
                        }.filter { value -> value.length <= 512 && value.matches(Regex("^(stun|stuns|turn|turns):[^\\s]+$")) }.distinct().take(8)
                        if (urls.isEmpty()) continue
                        val username = item.optString("username").takeIf(String::isNotBlank)
                        val credential = item.optString("credential").takeIf(String::isNotBlank)
                        if (urls.any { it.startsWith("turn:") || it.startsWith("turns:") } &&
                            (username == null || credential == null || username.length > 256 || credential.length > 512)) continue
                        servers += IceServerConfig(urls, username, credential)
                    }
                    if (servers.isEmpty()) return
                    cachedIceServers = servers
                    iceServersExpiresAtSeconds = parsed.optLong("expiresAt", 0L).coerceAtLeast(0L)
                    turnRelayAvailable = parsed.optBoolean("relayAvailable", false) && servers.any { server -> server.urls.any { it.startsWith("turn:") || it.startsWith("turns:") } }
                }
            }
        })
    }

    fun askChat(baseUrl: String, gatewayToken: String, provider: String, prompt: String, done: (Result<String>) -> Unit) {
        if (rejectIfOnlineAiDisabled(done)) return
        // This endpoint may carry a bearer token. Reuse the pairing URL policy so a
        // misconfigured HTTP URL can never leak gateway credentials over cleartext.
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return }
        val safeToken = runCatching { VoiceGatewaySettings.validateGatewaySessionToken(gatewayToken, minLength = 20) }
            .getOrElse { done(Result.failure(it)); return }
        val normalizedProvider = provider.trim().uppercase()
        if (normalizedProvider !in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")) {
            done(Result.failure(IllegalArgumentException("Unsupported AI provider.")))
            return
        }
        if (prompt.isBlank()) {
            done(Result.failure(IllegalArgumentException("Prompt cannot be empty.")))
            return
        }
        val body = JSONObject().put("provider", normalizedProvider).put("prompt", prompt.take(12000))
        val builder = Request.Builder().url("$safeBaseUrl/api/chat")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        builder.header("Authorization", "Bearer $safeToken")
        val aiCall = visionClient.newCall(builder.build())
        enqueueOnlineAiCall(aiCall, done) { response, raw ->
            if (!response.isSuccessful) Result.failure(IllegalStateException(runCatching {
                sanitizeVisionText(JSONObject(raw).optString("error", "HTTP ${response.code}"), 240)
            }.getOrDefault("HTTP ${response.code}"))) else runCatching {
                JSONObject(raw).let { body ->
                    val actual = body.optString("provider", provider)
                    val route = if (body.optString("routing") == "automatic_failover") "Auto route → $actual" else "Provider → $actual"
                    "$route\n\n${body.getString("answer")}"
                }
            }
        }
    }

    private fun stableVoiceSocialRequestId(platform: String, exactText: String): Pair<String, String> {
        val context = appContext ?: error("App context is unavailable; social publish was not submitted.")
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((platform + "\u0000" + exactText).toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val preferences = context.getSharedPreferences("social_publish_replay_guard", android.content.Context.MODE_PRIVATE)
        val key = "voice_request_$fingerprint"
        synchronized(DeviceLinkManager) {
            val existing = preferences.getString(key, null)
            if (!existing.isNullOrBlank()) return existing to key
            val created = UUID.randomUUID().toString().replace("-", "")
            check(preferences.edit().putString(key, created).commit()) {
                "Could not persist the social request ID safely; no post was submitted."
            }
            return created to key
        }
    }

    fun hasPendingVoiceSocialRequest(context: Context, platform: String, exactText: String): Boolean {
        if (platform.isBlank() || exactText.isBlank()) return false
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((platform.trim().lowercase() + "\u0000" + exactText).toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val preferences = context.applicationContext.getSharedPreferences(
            "social_publish_replay_guard", android.content.Context.MODE_PRIVATE
        )
        return !preferences.getString("voice_request_$fingerprint", null).isNullOrBlank()
    }

    /** Explicit user-reviewed recovery for a voice post whose provider outcome was uncertain. */
    fun clearUncertainVoiceSocialRequest(
        context: Context, platform: String, exactText: String, userConfirmedAccountInspection: Boolean
    ): Boolean {
        if (!userConfirmedAccountInspection || platform.isBlank() || exactText.isBlank()) return false
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((platform.trim().lowercase() + "\u0000" + exactText).toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val preferences = context.applicationContext.getSharedPreferences(
            "social_publish_replay_guard", android.content.Context.MODE_PRIVATE
        )
        synchronized(DeviceLinkManager) {
            return preferences.edit().remove("voice_request_$fingerprint").commit()
        }
    }

    private fun clearVoiceSocialRequestId(key: String, requestId: String) {
        val context = appContext ?: return
        val preferences = context.getSharedPreferences("social_publish_replay_guard", android.content.Context.MODE_PRIVATE)
        synchronized(DeviceLinkManager) {
            if (preferences.getString(key, null) == requestId) {
                check(preferences.edit().remove(key).commit()) {
                    "The accepted social publish receipt could not clear its local replay key."
                }
            }
        }
    }

    fun publishSocialPost(
        baseUrl: String,
        gatewayToken: String,
        platform: String,
        exactText: String,
        userConfirmed: Boolean,
        confirmedPlatform: String,
        confirmedText: String,
        firebaseIdToken: String,
        onCall: ((Call) -> Unit)? = null,
        done: (Result<String>) -> Unit
    ): Call? {
        if (!onlineAiAllowed()) {
            done(Result.failure(IllegalStateException("Online AI permission is off. Social publishing was blocked.")))
            return null
        }
        val normalizedPlatform = platform.trim().lowercase()
        if (!userConfirmed || !confirmedPlatform.trim().equals(normalizedPlatform, true) || confirmedText != exactText) {
            done(Result.failure(IllegalStateException("Exact social post preview approval is required")))
            return null
        }
        val characterLength = if (normalizedPlatform in setOf("bluesky", "x")) exactText.codePointCount(0, exactText.length) else exactText.length
        val limit = when (normalizedPlatform) {
            "bluesky" -> 300
            "linkedin" -> 3000
            "telegram", "mastodon" -> 5000
            "x" -> 280
            else -> 0
        }
        if (limit == 0 || exactText.isBlank() || characterLength > limit) {
            done(Result.failure(IllegalArgumentException("Unsupported platform or post length (limit: ${if (limit == 0) 0 else limit} characters)")))
            return null
        }
        if (firebaseIdToken.isBlank() || firebaseIdToken.length > 8192) {
            done(Result.failure(IllegalStateException("Sign in to the authorized Firebase owner account before social publishing.")))
            return null
        }
        val (requestId, requestKey) = runCatching {
            stableVoiceSocialRequestId(normalizedPlatform, exactText)
        }.getOrElse {
            done(Result.failure(it))
            return null
        }
        val body = JSONObject().put("platform", normalizedPlatform).put("text", exactText)
            .put("preview", exactText).put("confirmed", true).put("requestId", requestId)
        return postAuthenticated(
            baseUrl, "/api/social/publish", gatewayToken, body,
            done = { response ->
                response.onSuccess { raw ->
                    val accepted = runCatching { JSONObject(raw) }.getOrNull()
                    if (accepted?.optBoolean("ok") == true && accepted.optString("platform") == normalizedPlatform) {
                        runCatching { clearVoiceSocialRequestId(requestKey, requestId) }
                    }
                }
                done(response)
            },
            onCall = onCall,
            extraHeaders = mapOf("X-Firebase-ID-Token" to firebaseIdToken)
        )
    }

    fun providerStatus(baseUrl: String, gatewayToken: String, done: (Result<String>) -> Unit) {
        if (rejectIfOnlineAiDisabled(done)) return
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return }
        val safeToken = runCatching { VoiceGatewaySettings.validateGatewaySessionToken(gatewayToken, minLength = 20) }
            .getOrElse { done(Result.failure(it)); return }
        val builder = Request.Builder().url("$safeBaseUrl/api/ai/providers").get()
        builder.header("Authorization", "Bearer $safeToken")
        val aiCall = requestClient.newCall(builder.build())
        enqueueOnlineAiCall(aiCall, done) { response, raw ->
            if (!response.isSuccessful) Result.failure(IllegalStateException("HTTP ${response.code}"))
            else Result.success(raw)
        }
    }

    fun summarize(baseUrl: String, gatewayToken: String, provider: String, text: String, done: (Result<String>) -> Unit) {
        postAuthenticated(baseUrl, "/api/ai/summarize", gatewayToken, JSONObject().put("provider", provider).put("text", text.take(18000)), done)
    }

    fun planTask(baseUrl: String, gatewayToken: String, provider: String, goal: String, done: (Result<String>) -> Unit) {
        postAuthenticated(baseUrl, "/api/agent/plan", gatewayToken, JSONObject().put("provider", provider).put("goal", goal.take(3000)), done)
    }

    fun studioWork(baseUrl: String, gatewayToken: String, provider: String, workspace: String, task: String, request: String, done: (Result<String>) -> Unit) {
        postAuthenticated(baseUrl, "/api/studio/work", gatewayToken,
            JSONObject().put("provider", provider).put("workspace", workspace).put("task", task).put("request", request.take(14000)), done)
    }

    fun expertAssist(baseUrl: String, gatewayToken: String, provider: String, domain: String, mode: String, question: String, done: (Result<String>) -> Unit) {
        postAuthenticated(baseUrl, "/api/expert/assist", gatewayToken,
            JSONObject().put("provider", provider).put("domain", domain).put("mode", mode).put("question", question.take(16000)), done)
    }

    fun compareProviders(baseUrl: String, gatewayToken: String, providers: List<String>, prompt: String, done: (Result<String>) -> Unit) {
        postAuthenticated(baseUrl, "/api/ai/compare", gatewayToken, JSONObject().put("providers", org.json.JSONArray(providers.distinct().take(3))).put("prompt", prompt.take(16000)), done)
    }

    private fun postAuthenticated(
        baseUrl: String,
        path: String,
        gatewayToken: String,
        body: JSONObject,
        done: (Result<String>) -> Unit,
        onCall: ((Call) -> Unit)? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Call? {
        if (!onlineAiAllowed()) {
            done(Result.failure(IllegalStateException("Online AI permission is off. Cloud request was blocked.")))
            return null
        }
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return null }
        val safeToken = runCatching { VoiceGatewaySettings.validateGatewaySessionToken(gatewayToken, minLength = 20) }
            .getOrElse { done(Result.failure(it)); return null }
        val builder = Request.Builder().url("$safeBaseUrl$path")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        builder.header("Authorization", "Bearer $safeToken")
        extraHeaders.forEach { (name, value) ->
            require(name.matches(Regex("[A-Za-z0-9-]{1,80}")) && value.isNotBlank() && value.length <= 8192) {
                "Invalid additional authenticated request header."
            }
            builder.header(name, value)
        }
        val call = requestClient.newCall(builder.build())
        enqueueOnlineAiCall(call, done, onCall) { response, raw ->
            if (!response.isSuccessful) Result.failure(IllegalStateException(runCatching {
                JSONObject(raw).optString("error", "HTTP ${response.code}")
            }.getOrDefault("HTTP ${response.code}"))) else Result.success(raw)
        }
        return call
    }

    fun analyzeScreen(baseUrl: String, gatewayToken: String, provider: String, prompt: String, jpeg: ByteArray, mode: String = "general", done: (Result<String>) -> Unit) {
        if (rejectIfOnlineAiDisabled(done)) return
        val safeBaseUrl = runCatching { normalizedRelayBaseUrl(baseUrl) }
            .getOrElse { done(Result.failure(it)); return }
        // The vision gateway currently supports Gemini, OpenAI and Anthropic,
        // plus automatic failover. Route other configured chat providers through
        // auto rather than silently sending an unsupported provider name.
        val normalizedProvider = when (provider.trim().uppercase()) {
            "GEMINI" -> "gemini"
            "OPENAI" -> "openai"
            "CLAUDE", "ANTHROPIC" -> "anthropic"
            "AUTO", "GROQ", "PERPLEXITY" -> "auto"
            else -> "auto"
        }
        val safePrompt = sanitizeVisionText(prompt, 4_000)
        val safeToken = runCatching {
            require(gatewayToken.length in 16..512 && gatewayToken.all { it.code in 0x21..0x7e }) {
                "A valid gateway session token is required."
            }
            gatewayToken
        }.getOrElse { done(Result.failure(it)); return }
        if (safePrompt.isBlank() || jpeg.isEmpty()) {
            done(Result.failure(IllegalArgumentException("A prompt and image are required.")))
            return
        }
        if (jpeg.size > 2_500_000) {
            done(Result.failure(IllegalArgumentException("Image is too large for a secure paired-device request (2.5 MB maximum).")))
            return
        }
        val safeMode = mode.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(40).ifBlank { "general" }
        val body = JSONObject().put("provider", normalizedProvider).put("prompt", safePrompt).put("mode", safeMode)
            .put("mimeType", "image/jpeg").put("imageBase64", Base64.encodeToString(jpeg, Base64.NO_WRAP))
        val builder = Request.Builder().url("$safeBaseUrl/api/vision")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        builder.header("Authorization", "Bearer $safeToken")
        val aiCall = visionClient.newCall(builder.build())
        enqueueOnlineAiCall(aiCall, done) { response, raw ->
            if (!response.isSuccessful) Result.failure(IllegalStateException(runCatching {
                sanitizeVisionText(JSONObject(raw).optString("error", "HTTP ${response.code}"), 240)
            }.getOrDefault("HTTP ${response.code}"))) else runCatching {
                JSONObject(raw).let { body ->
                    val actual = sanitizeVisionText(body.optString("provider", provider), 32)
                    val answer = sanitizeVisionText(body.getString("answer"), 4_000)
                    val route = if (body.optString("routing") == "automatic_failover") "Auto vision route → $actual" else "Vision provider → $actual"
                    "$route\n\n$answer"
                }
            }
        }
    }

    fun updateSharePermissions(permissions: JSONObject): Boolean = socket?.send(JSONObject().put("type", "permission_update").put("permissions", permissions).toString()) == true
    fun requestDataShare(targetDeviceId: String, category: String, requestId: String, itemLabel: String = ""): Boolean = socket?.send(JSONObject().put("type", "data_share_request").put("targetDeviceId", targetDeviceId).put("category", category).put("itemLabel", itemLabel).put("requestId", requestId).toString()) == true
    fun respondDataShare(requesterDeviceId: String, category: String, requestId: String, approved: Boolean, minutes: Int = 5): Boolean = socket?.send(JSONObject().put("type", "data_share_response").put("requesterDeviceId", requesterDeviceId).put("category", category).put("requestId", requestId).put("approved", approved).put("minutes", minutes).toString()) == true
    fun sendSharedPayload(targetDeviceId: String, category: String, requestId: String, fileName: String, mimeType: String, base64Payload: String, sizeBytes: Long, sha256: String, contentType: String = "file"): Boolean {
        if (requestId.isBlank() || sizeBytes !in 1L..650_000L || !sha256.matches(Regex("[a-fA-F0-9]{64}")) || base64Payload.length > 900_000 || contentType !in setOf("file", "clipboard_text")) return false
        val payload = JSONObject().put("fileName", fileName.take(120)).put("mimeType", mimeType.take(100))
            .put("contentType", contentType).put("sizeBytes", sizeBytes).put("sha256", sha256.lowercase()).put("payload", base64Payload)
        if (category == "clipboard" && contentType == "clipboard_text")
            return sendEncryptedPeerMessage(targetDeviceId, "clipboard_payload", payload, requestId)
        return sendEncryptedPeerMessage(targetDeviceId, "data_share_payload", payload, requestId, category = category)
    }
    fun sendClipboardText(targetDeviceId: String, requestId: String, text: String): Boolean {
        if (text.isBlank() || text.length > 20000) return false
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            sendSharedPayload(
                targetDeviceId, "clipboard", requestId, "clipboard.txt", "text/plain",
                Base64.encodeToString(bytes, Base64.NO_WRAP), bytes.size.toLong(), digest, "clipboard_text"
            )
        } finally {
            bytes.fill(0)
        }
    }
    fun startFileTransfer(targetDeviceId: String, requestId: String, transferId: String, fileName: String, sizeBytes: Long, chunkCount: Int, sha256: String): Boolean {
        if (targetDeviceId.isBlank() || requestId.isBlank() || !transferId.matches(Regex("[A-Za-z0-9_-]{12,64}")) || sizeBytes !in 1L..DeviceFileTransferProtocol.MAX_FILE_BYTES || chunkCount !in 1..DeviceFileTransferProtocol.MAX_CHUNKS || sha256.matches(Regex("[a-fA-F0-9]{64}")).not() || DeviceFileTransferProtocol.chunkCount(sizeBytes) != chunkCount) return false
        return socket?.send(JSONObject().put("type", "file_transfer_start").put("targetDeviceId", targetDeviceId).put("requestId", requestId).put("transferId", transferId).put("fileName", fileName.take(120)).put("sizeBytes", sizeBytes).put("chunkCount", chunkCount).put("sha256", sha256.lowercase()).toString()) == true
    }
    fun sendFileTransferChunk(targetDeviceId: String, transferId: String, index: Int, bytes: ByteArray): Boolean {
        if (transferId.isBlank() || index !in 0 until DeviceFileTransferProtocol.MAX_CHUNKS || bytes.isEmpty() || bytes.size > DeviceFileTransferProtocol.CHUNK_BYTES) return false
        val payload = JSONObject().put("payload", Base64.encodeToString(bytes, Base64.NO_WRAP))
        return sendEncryptedPeerMessage(targetDeviceId, "file_transfer_chunk", payload, transferId, index)
    }
    fun requestFileTransferResume(sourceDeviceId: String, transferId: String, chunkCount: Int, missingIndexes: List<Int>): Boolean {
        if (sourceDeviceId.isBlank() || !transferId.matches(Regex("[A-Za-z0-9_-]{12,64}")) ||
            chunkCount !in 1..DeviceFileTransferProtocol.MAX_CHUNKS || missingIndexes.size > chunkCount ||
            missingIndexes.size > DeviceFileTransferProtocol.MAX_CHUNKS ||
            missingIndexes.any { it !in 0 until chunkCount } || missingIndexes.distinct().size != missingIndexes.size) return false
        val indexes = JSONArray()
        missingIndexes.forEach(indexes::put)
        return socket?.send(JSONObject().put("type", "file_transfer_resume")
            .put("targetDeviceId", sourceDeviceId).put("transferId", transferId)
            .put("chunkCount", chunkCount).put("missingIndexes", indexes).toString()) == true
    }
    fun acknowledgeFileTransfer(targetDeviceId: String, transferId: String, index: Int, complete: Boolean = false, ok: Boolean = true): Boolean =
        socket?.send(JSONObject().put("type", "file_transfer_ack").put("targetDeviceId", targetDeviceId).put("transferId", transferId).put("index", index).put("complete", complete).put("ok", ok).toString()) == true
    fun cancelFileTransfer(targetDeviceId: String, transferId: String, reason: String = "cancelled"): Boolean =
        socket?.send(JSONObject().put("type", "file_transfer_cancel").put("targetDeviceId", targetDeviceId).put("transferId", transferId).put("reason", reason.take(120)).toString()) == true


    private fun sendE2EKeyOffer(targetDeviceId: String): Boolean =
        socket?.send(JSONObject().put("type", "e2e_key_offer").put("targetDeviceId", targetDeviceId).put("publicKey", e2eCrypto.publicKeyBase64()).toString()) == true

    fun confirmE2EPeer(peerId: String, fingerprint: String): Boolean {
        val state = peerKeys[peerId] ?: return false
        if (state.fingerprint != fingerprint) return false
        state.localConfirmed = true
        return socket?.send(JSONObject().put("type", "e2e_key_confirm").put("targetDeviceId", peerId).put("fingerprint", fingerprint).toString()) == true
    }

    private fun clearVisualFrameState(peerId: String) {
        nextVisualFrameSequence.keys.removeAll { it.startsWith(peerId + ":") }
        synchronized(receivedVisualFrameLock) {
            receivedVisualFrameSequence.keys.removeAll { it.startsWith(peerId + ":") }
        }
    }

    /** Clear all ephemeral peer keys and replay windows at a transport boundary. */
    private fun clearAllPeerE2EState() {
        peerKeys.values.forEach { it.key.fill(0) }
        peerKeys.clear()
        e2eCrypto = DeviceE2ECrypto.create()
        nextVisualFrameSequence.clear()
        synchronized(receivedVisualFrameLock) { receivedVisualFrameSequence.clear() }
    }

    fun isE2ETrusted(peerId: String): Boolean =
        peerKeys[peerId]?.let { it.localConfirmed && it.remoteConfirmed } == true

    fun sendSignal(targetDeviceId: String, signal: JSONObject): Boolean = socket?.send(JSONObject().put("type", "signal").put("targetDeviceId", targetDeviceId).put("signal", signal).toString()) == true
    /** Sends a bounded voice-call control message only over the mutually verified E2E peer channel. */
    fun sendVoiceCallSignal(
        targetDeviceId: String,
        signalType: String,
        callId: String,
        data: JSONObject = JSONObject()
    ): Boolean {
        val allowedSignals = setOf(
            "voice_call_invite", "voice_call_accept", "voice_call_reject",
            "voice_call_busy", "voice_call_offer", "voice_call_answer",
            "voice_call_ice", "voice_call_end"
        )
        if (targetDeviceId.isBlank() || !isE2ETrusted(targetDeviceId) ||
            signalType !in allowedSignals ||
            !callId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
            data.toString().length > 90_000) return false
        if (signalType in setOf("voice_call_offer", "voice_call_answer") &&
            data.optString("sdp").let { it.isBlank() || it.length > 80_000 }) return false
        if (signalType == "voice_call_ice" &&
            (data.optString("candidate").isBlank() || data.optString("candidate").length > 4096 ||
                data.optString("sdpMLineIndex").toIntOrNull() !in 0..65535)) return false
        val envelope = JSONObject()
            .put("callId", callId)
            .put("signalType", signalType)
            .put("createdAt", System.currentTimeMillis())
            .put("data", JSONObject(data.toString()))
        return sendEncryptedPeerMessage(targetDeviceId, signalType, envelope, callId)
    }

    fun requestRemoteControl(targetDeviceId: String, minutes: Int = 5): Boolean = socket?.send(JSONObject().put("type", "control_request").put("targetDeviceId", targetDeviceId).put("minutes", minutes.coerceIn(1, 5)).toString()) == true
    fun respondRemoteControl(requesterDeviceId: String, approved: Boolean, minutes: Int = 5): Boolean = socket?.send(JSONObject().put("type", "control_response").put("requesterDeviceId", requesterDeviceId).put("approved", approved).put("minutes", minutes.coerceIn(1, 5)).toString()) == true
    private fun policyValue(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        is JSONArray -> (0 until value.length()).map { policyValue(value.opt(it)) }
        is JSONObject -> {
            val mapped = linkedMapOf<String, Any?>()
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                mapped[key] = policyValue(value.opt(key))
            }
            mapped
        }
        else -> value
    }

    fun sendAction(targetDeviceId: String, action: JSONObject): Boolean {
        val actionId = java.util.UUID.randomUUID().toString().replace("-", "")
        return sendActionWithId(targetDeviceId, actionId, action)
    }

    /**
     * Remote workflow control is deliberately disabled until the Windows companion and relay
     * implement the matching authenticated request/response protocol. Never send a message kind
     * that the relay does not route or the PC cannot safely execute.
     */
    @Deprecated("Windows remote workflow control is not implemented end-to-end yet.")
    fun sendRemoteWorkflowControl(targetDeviceId: String, command: String, workflowId: String = ""): String? {
        onStatus?.invoke("Windows workflow control is unavailable in this companion build; no command was sent.")
        return null
    }

    /** Send a restricted remote action with a caller-owned correlation ID. Register the
     * matching result listener before calling this method to avoid a fast-response race. */
    fun sendActionWithId(
        targetDeviceId: String, actionId: String, action: JSONObject,
        requiresUserConfirmation: Boolean = true
    ): Boolean {
        if (targetDeviceId.isBlank() || !actionId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        val kind = action.optString("kind").trim()
        if (kind.isBlank() || kind.length > 64) return false
        val actionFields = linkedMapOf<String, Any?>()
        val actionKeys = action.keys()
        while (actionKeys.hasNext()) {
            val key = actionKeys.next()
            val value = action.opt(key)
            actionFields[key] = if (value == JSONObject.NULL) null else value
        }
        // This sender targets Windows only; never accept the broader Android
        // accessibility schema as a fallback for a Windows command.
        if (!requiresUserConfirmation) return false
        if (!RemoteActionRequestPolicy.isValidWindowsAction(actionFields)) return false
        val protocolAction = UniversalCommandActionMapping.fromLegacyKind(kind) ?: return false
        val request = UniversalCommandProtocol.Request(
            commandId = actionId,
            idempotencyKey = actionId,
            target = "windows.desktop",
            action = protocolAction,
            payload = action.toString(),
            requiresUserConfirmation = requiresUserConfirmation
        )
        if (!request.isValid()) return false
        return sendEncryptedPeerMessage(
            targetDeviceId, "remote_action", JSONObject(request.toWire()),
            actionId, -1, kind
        )
    }
    /**
     * Dispatch one paired-PC action and wait for its authenticated, actionId-correlated result.
     * Must be called from a worker thread, never the Android main thread. A timeout is an
     * uncertain outcome: callers must inspect the target app before considering a retry.
     */
    fun sendActionAndAwaitResult(
        targetDeviceId: String,
        action: JSONObject,
        timeoutMs: Long = 45000,
        requiresUserConfirmation: Boolean = true
    ): RemoteActionResult? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        if (targetDeviceId.isBlank() || timeoutMs !in 1L..60000L) return null
        val actionKind = action.optString("kind").trim()
        if (actionKind.isBlank() || actionKind.length > 32 || !isE2ETrusted(targetDeviceId)) return null
        val actionId = java.util.UUID.randomUUID().toString().replace("-", "")
        val pending = PendingRemoteAction(targetDeviceId, actionKind)
        if (pendingRemoteActions.putIfAbsent(actionId, pending) != null) return null
        try {
            if (!sendActionWithId(targetDeviceId, actionId, action, requiresUserConfirmation)) return null
            if (!pending.completed.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                val decision = RemoteActionResultPolicy.uncertainTimeout()
                return RemoteActionResult(
                    targetDeviceId, actionId, actionKind, decision.success,
                    decision.result, decision.outcome, decision.automaticRetry
                )
            }
            return pending.result
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            val decision = RemoteActionResultPolicy.uncertainTimeout(
                "Waiting for the authenticated Windows result was interrupted after dispatch. The action outcome is unknown. Inspect the target application; do not resend automatically."
            )
            return RemoteActionResult(
                targetDeviceId, actionId, actionKind, decision.success,
                decision.result, decision.outcome, decision.automaticRetry
            )
        } finally {
            pendingRemoteActions.remove(actionId, pending)
        }
    }

    /**
     * [ok] describes local dispatch only. Without independently matched target evidence,
     * the wire-level success flag must remain false and the outcome unverified.
     */
    fun sendRemoteActionResult(
        targetDeviceId: String,
        actionId: String,
        actionKind: String,
        result: String,
        dispatchAccepted: Boolean = true
    ): Boolean {
        if (!actionId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        if (actionKind.isBlank() || actionKind.length > 32 ||
            result.isBlank() || result.length > 14000) return false
        // This callback has no independent target-app evidence. A locally
        // successful dispatch is therefore EXECUTED_UNVERIFIED, never VERIFIED.
        // Do not let a PC workflow interpret that as permission to advance.
        val safeResult = if (dispatchAccepted) {
            "EXECUTED_UNVERIFIED: $result".take(14000)
        } else result
        val protocolResponse = UniversalCommandProtocol.Response(
            commandId = actionId,
            outcome = if (dispatchAccepted) UniversalCommandProtocol.Outcome.EXECUTED_UNVERIFIED
                else UniversalCommandProtocol.Outcome.REJECTED,
            reason = safeResult.take(256),
            evidence = emptyList()
        )
        val resultPayload = JSONObject().put("ok", false).put("result", safeResult)
            .put("action_kind", actionKind)
        protocolResponse.toWire().forEach { (key, value) -> resultPayload.put(key, value) }
        return sendEncryptedPeerMessage(
            targetDeviceId, "remote_action_result", resultPayload,
            actionId, -1, actionKind
        )
    }
    private fun sendEncryptedPeerMessage(targetDeviceId: String, kind: String, payload: JSONObject, correlationId: String, index: Int = -1, actionKind: String = "", category: String? = null): Boolean {
        val state = peerKeys[targetDeviceId] ?: return false
        if (!state.localConfirmed || !state.remoteConfirmed || sessionId.isNullOrBlank() || deviceId.isNullOrBlank()) {
            onStatus?.invoke("Encrypted send blocked: verify the peer fingerprint on both devices first.")
            return false
        }
        val correlation = when (kind) {
            "file_transfer_chunk" -> "$correlationId:$index"
            "data_share_payload" -> correlationId + "|" + category.orEmpty()
            else -> correlationId
        }
        val aad = "$sessionId|$deviceId|$targetDeviceId|$kind|$correlation".toByteArray(Charsets.UTF_8)
        val plain = payload.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            DeviceE2ECrypto.encrypt(state.key, plain, aad)
        } finally {
            plain.fill(0)
            aad.fill(0)
        }
        val message = JSONObject().put("type", "e2e_message").put("targetDeviceId", targetDeviceId)
            .put("messageKind", kind).put("nonce", sealed.nonce).put("ciphertext", sealed.ciphertext)
        if (kind == "file_transfer_chunk") message.put("transferId", correlationId).put("index", index)
        if (kind == "clipboard_payload" || kind == "task_handoff" || kind == "task_handoff_response" || kind == "translation_request" || kind == "translation_response" || kind == "library_status_request" || kind == "library_status_response" || kind == "wellbeing_settings_proposal" || kind == "remote_workflow_control" || kind == "remote_workflow_control_result" || kind.startsWith("voice_call_")) message.put("requestId", correlationId)
        if (kind == "data_share_payload") message.put("requestId", correlationId).put("category", category.orEmpty())
        if (kind == "remote_action" || kind == "remote_action_result") message.put("actionId", correlationId).put("actionKind", actionKind.ifBlank { payload.optString("kind", "unknown") })
        return socket?.send(message.toString()) == true
    }
        /** Broadcast only a coarse activity timestamp to online, mutually verified paired devices. */
    /** Share destinations and timing only; the receiver must separately approve them locally. */
    fun sendWellbeingSettingsProposal(targetDeviceId: String): Boolean {
        if (!WellbeingCheckInPolicy.isValidDeviceId(targetDeviceId) || !isE2ETrusted(targetDeviceId)) return false
        val context = appContext ?: return false
        val settings = WellbeingCheckInStore(context).settings()
        if (!WellbeingCheckInPolicy.validPhoneNumber(settings.primaryNumber) ||
            (settings.alternateNumber.isNotBlank() && !WellbeingCheckInPolicy.validPhoneNumber(settings.alternateNumber))) {
            onStatus?.invoke("पहले Wellbeing settings में valid primary number save करें.")
            return false
        }
        val now = System.currentTimeMillis()
        val payload = JSONObject()
            .put("createdAt", now)
            .put("primaryNumber", settings.primaryNumber)
            .put("alternateNumber", settings.alternateNumber)
            .put("thresholdHours", settings.thresholdHours)
            .put("quietStartMinutes", settings.quietStartMinutes)
            .put("quietEndMinutes", settings.quietEndMinutes)
        val requestId = UUID.randomUUID().toString().replace("-", "")
        return sendEncryptedPeerMessage(targetDeviceId, "wellbeing_settings_proposal", payload, requestId)
    }

    fun broadcastPresenceActivity(observedAt: Long = System.currentTimeMillis()): Int {
        val now = System.currentTimeMillis()
        if (observedAt <= 0L || observedAt > now + 60_000L || observedAt < now - 120_000L) return 0
        val payload = JSONObject().put("observedAt", observedAt)
        return pairedDeviceSnapshots.values.count { peer ->
            if (!peer.online) return@count false
            val clock = lastPresenceBroadcastAt.computeIfAbsent(peer.id) { AtomicLong(0L) }
            val previous = clock.get()
            if (now - previous < 30_000L || !clock.compareAndSet(previous, now)) return@count false
            val sent = sendEncryptedPeerMessage(peer.id, "presence_activity", payload, "")
            if (!sent) clock.compareAndSet(now, previous)
            sent
        }
    }

    fun revokePairedDevice(targetDeviceId: String): Boolean = socket?.send(JSONObject().put("type", "revoke_device").put("targetDeviceId", targetDeviceId).toString()) == true
    fun leavePairedSession(): Boolean = socket?.send(JSONObject().put("type", "leave_session").toString()) == true
    @Deprecated("An actionId and mutually verified E2E peer key are required")
    fun sendRemoteActionResult(targetDeviceId: String, actionKind: String, result: String): Boolean = false
    fun requestPcOcr(targetDeviceId: String): Boolean =
        sendAction(targetDeviceId, JSONObject().put("kind", "ocr"))

    fun requestPcFileList(targetDeviceId: String, relativePath: String = ""): Boolean =
        sendAction(targetDeviceId, JSONObject().put("kind", "file_list").put("path", relativePath.take(500)))

    fun requestPcTextPreview(targetDeviceId: String, relativePath: String): Boolean =
        if (relativePath.isBlank()) false else sendAction(targetDeviceId,
            JSONObject().put("kind", "file_read").put("path", relativePath.take(500)))

    @Deprecated("Plaintext peer chat is disabled; use a mutually verified E2E peer channel.")
    fun sendChat(message: String): Boolean = false
    fun sendTaskHandoff(targetDeviceId: String, title: String, description: String, steps: List<String>): Boolean {
        if (targetDeviceId.isBlank() || title.isBlank() || description.isBlank()) return false
        val taskId = java.util.UUID.randomUUID().toString().replace("-", "")
        val cleanSteps = JSONArray()
        steps.take(12).forEach { cleanSteps.put(it.take(300)) }
        val task = JSONObject().put("id", taskId).put("title", title.trim().take(120))
            .put("description", description.trim().take(3000)).put("steps", cleanSteps)
        val payload = JSONObject().put("task", task).put("expiresAt", System.currentTimeMillis() + 15 * 60_000L)
        return sendEncryptedPeerMessage(targetDeviceId, "task_handoff", payload, taskId)
    }
    fun respondTaskHandoff(fromDeviceId: String, taskId: String, accepted: Boolean, note: String = ""): Boolean {
        if (!taskId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        return sendEncryptedPeerMessage(fromDeviceId, "task_handoff_response",
            JSONObject().put("accepted", accepted).put("note", note.take(300)), taskId)
    }
    /** Request a read-only, consent-gated PC model-library inventory over the verified E2E channel. */
    fun requestPcLibraryStatus(targetDeviceId: String): String? {
        if (targetDeviceId.isBlank() || !isE2ETrusted(targetDeviceId)) return null
        val now = System.currentTimeMillis()
        pendingLibraryStatus.entries.removeIf { now - it.value.createdAt !in 0..120_000L }
        if (pendingLibraryStatus.size >= 10) {
            onStatus?.invoke("Too many PC Library status requests are pending.")
            return null
        }
        val requestId = UUID.randomUUID().toString().replace("-", "")
        val payload = JSONObject()
            .put("schema", "shraddha-library-status-request/v1")
            .put("requestedAt", now)
        val pending = PendingLibraryStatus(targetDeviceId, now)
        pendingLibraryStatus[requestId] = pending
        return if (sendEncryptedPeerMessage(targetDeviceId, "library_status_request", payload, requestId)) requestId
        else { pendingLibraryStatus.remove(requestId, pending); null }
    }

    fun requestPcTranslation(targetDeviceId: String, text: String, sourceLanguage: String, targetLanguage: String): String? {
        val cleanText = text.trim()
        val source = sourceLanguage.trim().lowercase()
        val target = targetLanguage.trim().lowercase()
        val allowed = setOf("hi", "mr", "sa", "en")
        if (targetDeviceId.isBlank() || cleanText.isBlank() || cleanText.length > 5000 ||
            source !in allowed || target !in allowed || source == target ||
            cleanText.contains(0.toChar())) return null
        val now = System.currentTimeMillis()
        // Expire both stale and future-dated entries. A wall-clock rollback must not
        // leave unusable requests occupying the bounded pending-request capacity.
        pendingTranslations.entries.removeIf { entry ->
            val age = now - entry.value.createdAt
            age !in 0..TranslationResponsePolicy.MAX_PENDING_AGE_MS
        }
        if (pendingTranslations.size >= 20) {
            onStatus?.invoke("Too many offline translation requests are pending. Wait for a response first.")
            return null
        }
        val requestId = UUID.randomUUID().toString().replace("-", "")
        val payload = JSONObject().put("text", cleanText).put("sourceLanguage", source)
            .put("targetLanguage", target).put("requestedAt", System.currentTimeMillis())
        pendingTranslations[requestId] = PendingTranslation(targetDeviceId, now, source, target)
        return if (sendEncryptedPeerMessage(targetDeviceId, "translation_request", payload, requestId)) requestId
        else { pendingTranslations.remove(requestId); null }
    }

    fun consumePcTranslationResponse(
        peerDeviceId: String,
        requestId: String,
        responseSource: String,
        responseTarget: String,
        ok: Boolean,
        translation: String,
        error: String
    ): Boolean {
        if (peerDeviceId.isBlank() || !requestId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        val pending = pendingTranslations[requestId] ?: return false
        val valid = TranslationResponsePolicy.isValid(
            requestId = requestId,
            peerId = peerDeviceId,
            nowMillis = System.currentTimeMillis(),
            expected = TranslationResponsePolicy.Expected(
                peerId = pending.peerId,
                createdAt = pending.createdAt,
                source = pending.source,
                target = pending.target
            ),
            responseSource = responseSource,
            responseTarget = responseTarget,
            ok = ok,
            translation = translation,
            error = error
        )
        if (!valid) {
            // A malformed response must not consume a legitimate pending request.
            return false
        }
        return pendingTranslations.remove(requestId, pending)
    }

    fun setControlMode(masterOnly: Boolean): Boolean = socket?.send(JSONObject().put("type", "set_control_mode").put("mode", if (masterOnly) "master" else "mutual").toString()) == true
    fun sendFrame(jpeg: ByteArray, frameType: Int = 1, targetDeviceId: String? = null): Boolean {
        if (jpeg.size !in 1..2_500_000 || !DeviceFrameValidation.isValidJpeg(jpeg) || frameType !in 1..2) return false
        val target = targetDeviceId?.trim().orEmpty()
        if (target.isBlank()) return false
        val state = peerKeys[target]
        if (state == null || !state.localConfirmed || !state.remoteConfirmed) {
            onStatus?.invoke("Visual sharing blocked: verify the target device fingerprint on both devices first.")
            return false
        }
        val localSession = sessionId ?: return false
        val localDevice = deviceId ?: return false
        val sequenceKey = target + ":" + frameType
        val sequence = nextVisualFrameSequence.computeIfAbsent(sequenceKey) { AtomicLong(0L) }.incrementAndGet()
        if (sequence <= 0L) return false
        return try {
            val aad = DeviceE2ECrypto.visualFrameAad(localSession, localDevice, target, frameType, sequence)
            val sealed = DeviceE2ECrypto.encrypt(state.key, jpeg, aad)
            val nonce = java.util.Base64.getDecoder().decode(sealed.nonce)
            val ciphertext = java.util.Base64.getDecoder().decode(sealed.ciphertext)
            val packet = DeviceFrameValidation.encodeForRelay(frameType, target, sequence, nonce, ciphertext)
            socket?.send(ByteString.of(*packet)) == true
        } catch (_: Exception) {
            onStatus?.invoke("Could not encrypt visual frame; frame was not sent.")
            false
        }
    }
    fun disconnect(context: Context, clearSavedCredentials: Boolean = false) {
        initialize(context)
        disconnect(clearSavedCredentials)
    }

    fun disconnect(clearSavedCredentials: Boolean = false) {
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectPending = false
        reconnectAttempts = 0
        clearAllPeerE2EState()
        pairedDeviceSnapshots.clear()
        if (clearSavedCredentials) appContext?.let { runCatching { DeviceCredentialStore(it).clear() } }
        lastBaseUrl = null
        lastPair = null
        socket?.close(1000, "User disconnected")
        socket = null
        sessionId = null
        deviceId = null
        deviceToken = null
        cachedIceServers = directStunFallback
        iceServersExpiresAtSeconds = 0L
        turnRelayAvailable = false
    }
}
