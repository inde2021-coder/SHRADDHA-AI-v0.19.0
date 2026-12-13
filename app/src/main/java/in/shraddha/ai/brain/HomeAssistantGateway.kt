package `in`.shraddha.ai.brain

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Response
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit as WaitTimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy

/** ByteArrayOutputStream whose backing buffer can be erased after parsing a response. */
private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
    fun wipe() {
        buf.fill(0)
        reset()
    }
}

/** HTTPS-only, allowlisted Home Assistant REST adapter. No arbitrary service or script execution. */
class HomeAssistantGateway(context: Context) {
    data class Config(val baseUrl: String, val token: String)
    data class Entity(val entityId: String, val name: String, val state: String, val domain: String, val unit: String = "", val deviceClass: String = "")

    private val store = EncryptedFeatureStore(context.applicationContext)
    private val client = OkHttpClient.Builder()
        // Never forward a bearer token through an HTTP redirect to another host or scheme.
        // Home Assistant API endpoints must respond directly on the configured HTTPS origin.
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun readBoundedBody(response: okhttp3.Response, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        val body = response.body ?: return ""
        body.byteStream().use { input ->
            val output = WipingByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() <= maxBytes - count) {
                        "Home Assistant response exceeded the configured size limit."
                    }
                    output.write(buffer, 0, count)
                }
                return output.toString(Charsets.UTF_8.name())
            } finally {
                buffer.fill(0)
                output.wipe()
            }
        }
    }

    fun saveConfig(baseUrl: String, token: String): Result<Unit> = runCatching {
        val normalized = normalizeBaseUrl(baseUrl)
        val safeToken = validateAccessToken(token)
        store.put(CONFIG_KEY, JSONObject().put("baseUrl", normalized).put("token", safeToken).toString()).getOrThrow()
        emergencyStop()
    }

    fun loadConfig(): Result<Config?> = runCatching {
        val raw = store.get(CONFIG_KEY).getOrThrow()
        if (raw.isBlank()) return@runCatching null
        val json = JSONObject(raw)
        Config(normalizeBaseUrl(json.getString("baseUrl")), validateAccessToken(json.getString("token")))
    }

    fun clearConfig(): Result<Unit> = runCatching {
        check(store.remove(CONFIG_KEY)) { "Could not clear encrypted Home Assistant settings." }
        emergencyStop()
    }

    fun listEntities(): Result<List<Entity>> = runCatching {
        val requestGeneration = emergencyStopGeneration.get()
        val config = loadConfig().getOrThrow() ?: error("Configure Home Assistant first.")
        val request = request(config, "/api/states").get().build()
        executeTracked(request, requestGeneration) { response ->
            check(response.isSuccessful) { "Home Assistant returned HTTP ${response.code}." }
            val body = readBoundedBody(response)
            val array = JSONArray(body)
            require(array.length() <= 5_000) { "Home Assistant returned too many entities." }
            (0 until array.length()).mapNotNull { i ->
                val item = array.getJSONObject(i)
                val entityId = item.optString("entity_id")
                val domain = entityId.substringBefore('.', "")
                if (!isSupportedEntityDomain(domain) || !ENTITY_ID.matches(entityId)) return@mapNotNull null
                val attrs = item.optJSONObject("attributes") ?: JSONObject()
                val friendlyName = safeDisplayText(attrs.optString("friendly_name").ifBlank { entityId }, 100)
                val state = safeDisplayText(item.optString("state"), 80)
                val deviceClass = safeDisplayText(attrs.optString("device_class"), 40)
                val safety = OperatorSafetyPolicy.assess(
                    action = "read_home_assistant_state",
                    target = "$entityId $friendlyName $deviceClass",
                    value = state
                )
                if (safety.risk != OperatorSafetyPolicy.Risk.LOW) return@mapNotNull null
                Entity(
                    entityId = entityId,
                    name = friendlyName,
                    state = state,
                    domain = domain,
                    unit = safeDisplayText(attrs.optString("unit_of_measurement"), 24),
                    deviceClass = deviceClass
                )
            }.sortedBy { it.name.lowercase() }
        }
    }

    /**
     * Discovers entities created by Home Assistant's official Matter integration through
     * its authenticated WebSocket entity registry. Commissioning/pairing remains in the
     * platform Matter controller; this method only discovers already-commissioned devices.
     */
    fun listMatterEntities(): Result<List<Entity>> = runCatching {
        val discoveryGeneration = emergencyStopGeneration.get()
        val config = loadConfig().getOrThrow() ?: error("Configure Home Assistant first.")
        val states = listEntities().getOrThrow().associateBy { it.entityId }
        val wsUrl = config.baseUrl.replaceFirst("https://", "wss://") + "/api/websocket"
        val done = CountDownLatch(1)
        activeMatterStops.add(done)
        val failure = AtomicReference<Throwable?>(null)
        val found = AtomicReference<List<Entity>>(emptyList())
        val clientForSocket = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        val socketRef = AtomicReference<WebSocket?>(null)
        activeMatterClients.add(clientForSocket)
        val authSent = java.util.concurrent.atomic.AtomicBoolean(false)
        val commandSent = java.util.concurrent.atomic.AtomicBoolean(false)
        val request = Request.Builder().url(wsUrl).build()
        val socket = try {
            clientForSocket.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    if (discoveryGeneration != emergencyStopGeneration.get()) {
                        failure.compareAndSet(null, IllegalStateException("Home Assistant discovery was stopped."))
                        done.countDown()
                        webSocket.cancel()
                        return
                    }
                    require(text.length <= 1_000_000 && hasSafeJsonNesting(text)) {
                        "Home Assistant WebSocket response exceeds the safe size or nesting limit."
                    }
                    val message = JSONObject(text)
                    when (message.optString("type")) {
                        "auth_required" -> {
                            if (authSent.compareAndSet(false, true) &&
                                !webSocket.send(JSONObject().put("type", "auth").put("access_token", config.token).toString())
                            ) {
                                failure.set(IllegalStateException("Home Assistant WebSocket authentication could not be sent."))
                                done.countDown()
                            }
                        }
                        "auth_ok" -> {
                            check(authSent.get()) { "Home Assistant authentication was not requested." }
                            if (discoveryGeneration != emergencyStopGeneration.get()) {
                                failure.compareAndSet(null, IllegalStateException("Home Assistant discovery was stopped."))
                                done.countDown()
                                webSocket.cancel()
                                return
                            }
                            if (commandSent.compareAndSet(false, true) &&
                                !webSocket.send(JSONObject().put("id", 1).put("type", "config/entity_registry/list").toString())
                            ) {
                                failure.set(IllegalStateException("Home Assistant Matter registry request could not be sent."))
                                done.countDown()
                            }
                        }
                        "auth_invalid" -> {
                            failure.set(IllegalStateException("Home Assistant rejected the saved WebSocket token."))
                            done.countDown()
                            webSocket.close(1000, "authentication rejected")
                        }
                        "result" -> if (message.optInt("id") == 1) {
                            check(authSent.get() && commandSent.get()) { "Home Assistant registry response arrived before authentication." }
                            check(discoveryGeneration == emergencyStopGeneration.get()) { "Home Assistant discovery was stopped." }
                            check(message.optBoolean("success")) { "Home Assistant Matter registry query failed." }
                            val rows = message.optJSONArray("result") ?: JSONArray()
                            require(rows.length() <= 5_000) { "Home Assistant Matter registry returned too many entities." }
                            val matter = ArrayList<Entity>()
                            for (index in 0 until rows.length()) {
                                val row = rows.optJSONObject(index) ?: continue
                                if (!row.optString("platform").equals("matter", ignoreCase = true)) continue
                                val entityId = row.optString("entity_id")
                                if (!ENTITY_ID.matches(entityId)) continue
                                val entity = states[entityId] ?: continue
                                if (isSupportedEntityDomain(entity.domain)) matter += entity
                            }
                            found.set(matter.distinctBy { it.entityId }.sortedBy { it.name.lowercase() })
                            done.countDown()
                            webSocket.close(1000, "Matter discovery complete")
                        }
                    }
                } catch (error: Throwable) {
                    failure.compareAndSet(
                        null,
                        IllegalStateException("Home Assistant Matter discovery returned an invalid or unsafe response.")
                    )
                    done.countDown()
                    webSocket.close(1011, "Matter discovery error")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                failure.compareAndSet(null, IllegalStateException("Home Assistant WebSocket connection failed."))
                done.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (done.count > 0L) {
                    failure.compareAndSet(null, IllegalStateException("Home Assistant closed the Matter discovery session early."))
                    done.countDown()
                }
            }
        })
        } catch (error: Throwable) {
            activeMatterStops.remove(done)
            activeMatterClients.remove(clientForSocket)
            clientForSocket.dispatcher.cancelAll()
            clientForSocket.connectionPool.evictAll()
            clientForSocket.dispatcher.executorService.shutdown()
            throw error
        }
        socketRef.set(socket)
        activeMatterSockets.add(socket)
        if (discoveryGeneration != emergencyStopGeneration.get()) {
            socket.cancel()
            done.countDown()
        }
        try {
            if (!done.await(18, WaitTimeUnit.SECONDS)) {
                error("Matter device discovery timed out. Check Home Assistant WebSocket access.")
            }
            check(discoveryGeneration == emergencyStopGeneration.get()) { "Home Assistant discovery was stopped." }
            failure.get()?.let { throw it }
            found.get()
        } finally {
            // Always release the WebSocket and its dedicated executor, including timeout/error paths.
            socketRef.get()?.let { activeMatterSockets.remove(it); it.cancel() }
            activeMatterStops.remove(done)
            activeMatterClients.remove(clientForSocket)
            clientForSocket.dispatcher.cancelAll()
            clientForSocket.connectionPool.evictAll()
            clientForSocket.dispatcher.executorService.shutdown()
        }
    }

    /** Every call is a specific allowlisted service and requires a fresh explicit confirmation. */
    fun callService(
        confirmed: Boolean,
        entityId: String,
        service: String,
        temperatureCelsius: Double? = null
    ): Result<String> = runCatching {
        val requestGeneration = emergencyStopGeneration.get()
        require(confirmed) { "Explicit confirmation is required before controlling a smart-home device." }
        require(ENTITY_ID.matches(entityId)) { "Invalid Home Assistant entity ID." }
        val domain = entityId.substringBefore('.')
        val allowed = ALLOWED_SERVICES[domain] ?: error("This Home Assistant domain is not supported.")
        require(service in allowed) { "This Home Assistant service is not allowlisted." }
        val data = JSONObject().put("entity_id", entityId)
        if (domain == "climate" && service == "set_temperature") {
            require(temperatureCelsius != null && temperatureCelsius.isFinite() && temperatureCelsius in 16.0..30.0) {
                "Climate temperature must be between 16°C and 30°C."
            }
            data.put("temperature", temperatureCelsius)
        } else {
            require(temperatureCelsius == null) { "Temperature is valid only for climate.set_temperature." }
        }
        val config = loadConfig().getOrThrow() ?: error("Configure Home Assistant first.")
        val request = request(config, "/api/services/$domain/$service")
            .post(data.toString().toRequestBody(JSON_MEDIA_TYPE)).build()
        executeTracked(request, requestGeneration) { response ->
            check(response.isSuccessful) { "Home Assistant returned HTTP ${response.code}." }
            "Home Assistant accepted $domain.$service for $entityId."
        }
    }

    private fun safeDisplayText(value: String, maxLength: Int): String =
        value.filterNot { character ->
            character.isISOControl() ||
                (Character.getType(character.code) == Character.FORMAT.toInt() &&
                    character.code !in setOf(0x200C, 0x200D))
        }.trim().take(maxLength)

    private inline fun <T> executeTracked(
        request: Request,
        generation: Long,
        block: (Response) -> T
    ): T {
        val call = client.newCall(request)
        activeRestCalls.add(call)
        if (generation != emergencyStopGeneration.get()) call.cancel()
        return try {
            call.execute().use { response ->
                check(generation == emergencyStopGeneration.get()) { "Home Assistant request was stopped." }
                val result = block(response)
                check(generation == emergencyStopGeneration.get()) { "Home Assistant request was stopped." }
                result
            }
        } finally {
            activeRestCalls.remove(call)
        }
    }

    private fun request(config: Config, path: String): Request.Builder =
        Request.Builder().url(config.baseUrl + path)
            .header("Authorization", "Bearer ${config.token}")
            .header("Accept", "application/json")

    companion object {
        private val activeRestCalls = ConcurrentHashMap.newKeySet<Call>()
        private val activeMatterSockets = ConcurrentHashMap.newKeySet<WebSocket>()
        private val activeMatterClients = ConcurrentHashMap.newKeySet<OkHttpClient>()
        private val activeMatterStops = ConcurrentHashMap.newKeySet<CountDownLatch>()
        private val emergencyStopGeneration = AtomicLong(0)

        fun emergencyStop() {
            emergencyStopGeneration.incrementAndGet()
            activeMatterStops.toList().forEach { it.countDown() }
            activeRestCalls.toList().forEach { call -> runCatching { call.cancel() } }
            activeRestCalls.clear()
            activeMatterSockets.toList().forEach { socket ->
                runCatching { socket.cancel() }
            }
            activeMatterClients.toList().forEach { client ->
                runCatching { client.dispatcher.cancelAll() }
                runCatching { client.connectionPool.evictAll() }
                runCatching { client.dispatcher.executorService.shutdown() }
            }
            activeMatterSockets.clear()
            activeMatterClients.clear()
        }

        internal fun hasSafeJsonNesting(json: String, maxDepth: Int = 32): Boolean {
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
                        '{', '[' -> if (++depth > maxDepth) return false
                        '}', ']' -> if (--depth < 0) return false
                        else -> if (character.code < 0x20 &&
                            character !in charArrayOf(' ', '\n', '\r', '\t')) return false
                    }
                }
            }
            return !inString && !escaped && depth == 0
        }

        private const val CONFIG_KEY = "home_assistant_config_v1"
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ENTITY_ID = Regex("^[a-z_]{2,24}\\.[a-z0-9_]{1,64}$")
        private val ALLOWED_DOMAINS = setOf("light", "switch", "fan", "climate", "cover", "sensor", "binary_sensor")
        private val ALLOWED_SERVICES = mapOf(
            "light" to setOf("turn_on", "turn_off", "toggle"),
            "switch" to setOf("turn_on", "turn_off", "toggle"),
            "fan" to setOf("turn_on", "turn_off", "toggle"),
            "climate" to setOf("set_temperature"),
            "cover" to setOf("open_cover", "close_cover", "stop_cover")
        )

        fun isSupportedEntityDomain(domain: String): Boolean = domain in ALLOWED_DOMAINS

        internal fun validateAccessToken(value: String): String {
            require(value.length in 16..4_096 && value == value.trim() &&
                value.none {
                    it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
                        Character.getType(it.code) == Character.FORMAT.toInt()
                }) { "A valid long-lived access token is required." }
            return value
        }

        fun normalizeBaseUrl(value: String): String {
            val input = value
            require(input == input.trim() && input.length in 9..500 && input.none {
                it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() ||
                    Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
            }) { "Home Assistant server URL is invalid." }
            val uri = URI(input)
            val host = uri.host
            require(uri.scheme.equals("https", true) && !host.isNullOrBlank()) {
                "Home Assistant must use HTTPS; insecure HTTP is blocked."
            }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null &&
                (uri.path.isNullOrBlank() || uri.path == "/") &&
                (uri.port == -1 || uri.port in 1..65535) &&
                (uri.rawAuthority.equals(host, true) ||
                    (uri.port > 0 && uri.rawAuthority.equals("$host:${uri.port}", true)))
            ) {
                "Use a valid Home Assistant HTTPS origin without credentials, custom paths, query or fragment."
            }
            val normalizedHost = if (host.startsWith("[") && host.endsWith("]")) host.lowercase()
                else java.net.IDN.toASCII(host, java.net.IDN.USE_STD3_ASCII_RULES).lowercase()
            return "https://$normalizedHost" + (if (uri.port != -1) ":${uri.port}" else "")
        }
    }
}
