package com.Lia.assistant.data

import java.util.Locale
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.SystemClock
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** HTTP failure from the secure voice/AI gateway, retaining status for retry policy. */
class GatewayRequestException(val statusCode: Int, message: String) : IllegalStateException(message)

/** Stores gateway URL and shared gateway credential encrypted with Android Keystore. */
object VoiceGatewaySettings {
    data class AgentReply(val text: String, val provider: String, val model: String?, val inputTokens: Long?, val outputTokens: Long?)
    data class Config(val baseUrl: String, val gatewayToken: String, val readError: String? = null)
    /** Public Render origin declared by render.yaml; users only need to supply the private gateway token. */
    const val DEFAULT_BASE_URL = "https://shraddha-ai-secure-relay-2bvz.onrender.com"
    private const val PREFS = "shraddha_voice_gateway"
    private const val PAYLOAD = "config_ciphertext"
    private const val IV = "config_iv"
    private const val ALIAS = "shraddha_voice_gateway_aes_v1"
    private data class ProviderCache(val baseUrl: String, val tokenFingerprint: String, val fetchedAt: Long, val providers: Set<String>, val models: Map<String, String>)

    internal data class ProviderCatalog(val providers: Set<String>, val models: Map<String, String>)

    internal fun parseProviderCatalog(raw: String): ProviderCatalog {
        val root = JSONObject(raw)
        val flags = root.optJSONObject("providers") ?: error("Gateway provider status is malformed.")
        val supported = listOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
        val providers = supported.filter { provider ->
            flags.optBoolean(if (provider == "CLAUDE") "anthropic" else provider.lowercase(Locale.ROOT))
        }.toSet()
        val models = linkedMapOf<String, String>()
        val catalog = root.optJSONArray("catalog") ?: JSONArray()
        for (index in 0 until minOf(catalog.length(), 10)) {
            val item = catalog.optJSONObject(index) ?: continue
            val name = item.optString("name").trim().lowercase(Locale.ROOT)
            val model = item.optString("model").trim()
            if (name in setOf("gemini", "openai", "groq", "anthropic", "perplexity") &&
                model.matches(Regex("[A-Za-z0-9._:/-]{1,160}"))) models[name] = model
        }
        return ProviderCatalog(providers, models)
    }
    @Volatile private var providerCache: ProviderCache? = null
    private fun tokenFingerprint(token: String): String {
        val tokenBytes = token.toByteArray(Charsets.UTF_8)
        val digest = try {
            MessageDigest.getInstance("SHA-256").digest(tokenBytes)
        } finally {
            tokenBytes.fill(0)
        }
        return try {
            digest.joinToString("") { "%02x".format(it) }
        } finally {
            digest.fill(0)
        }
    }

    private val http = OkHttpClient.Builder()
        // Login passwords and bearer sessions must never be forwarded to redirect targets.
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    /**
     * Validate and canonicalize the HTTPS origin before credentials are sent.
     * Gateway credentials must never be sent to local, single-label, or non-standard-port hosts.
     */
    internal fun validateGatewaySessionToken(value: String, minLength: Int = 16): String {
        require(value.length in minLength..512 && value.all { it.code in 0x21..0x7e }) {
            "Gateway session token must be bounded printable ASCII without whitespace or hidden controls."
        }
        return value
    }

    internal fun validateBaseUrl(baseUrl: String): String {
        val input = baseUrl
        require(input == input.trim() && input.length in 9..500 &&
            input.none { it.isWhitespace() || Character.getType(it.code) == Character.CONTROL.toInt() || Character.getType(it.code) == Character.FORMAT.toInt() } &&
            !input.contains('\\')) { "Backend URL is invalid" }
        val uri = java.net.URI(input)
        require(uri.scheme.equals("https", ignoreCase = true) && uri.rawAuthority != null &&
            uri.userInfo == null && uri.query == null && uri.fragment == null &&
            (uri.path.isNullOrBlank() || uri.path == "/") &&
            (uri.port == -1 || uri.port == 443)
        ) { "Backend URL must be a standard HTTPS origin without credentials, custom paths, query or fragment" }
        val host = uri.host ?: throw IllegalArgumentException("Backend hostname is invalid")
        require(uri.rawAuthority.equals(host, ignoreCase = true) ||
            uri.rawAuthority.equals("$host:443", ignoreCase = true)
        ) { "Backend URL authority is invalid" }
        val asciiHost = java.net.IDN.toASCII(host, java.net.IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        val numericAddressHost = asciiHost.matches(
            Regex("(?i)(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*")
        )
        val blockedSuffixes = setOf(
            ".localhost", ".local", ".internal", ".lan", ".home", ".home.arpa",
            ".test", ".invalid", ".example", ".onion", ".corp", ".intranet"
        )
        require(asciiHost.length in 4..253 && !asciiHost.endsWith('.') &&
            asciiHost.contains('.') && !asciiHost.startsWith('[') &&
            !numericAddressHost && blockedSuffixes.none { asciiHost.endsWith(it) } &&
            asciiHost.split('.').all { label ->
                label.length in 1..63 && label.first().isLetterOrDigit() &&
                    label.last().isLetterOrDigit() && label.all { it.isLetterOrDigit() || it == '-' }
            }) { "Backend hostname must be a public DNS hostname" }
        return "https://$asciiHost"
    }

    internal fun requireFreshKeyAllowed(hasCiphertext: Boolean, hasIv: Boolean) {
        require(!hasCiphertext && !hasIv) {
            "Voice Gateway encryption key is missing; refusing to replace existing encrypted settings."
        }
    }

    private fun keyForEncryption(context: Context): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        requireFreshKeyAllowed(prefs.contains(PAYLOAD), prefs.contains(IV))
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun encrypt(context: Context, value: String): Pair<String, String> {
        val clear = value.toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keyForEncryption(context))
            val encrypted = cipher.doFinal(clear)
            val iv = cipher.iv
            try {
                return Base64.encodeToString(encrypted, Base64.NO_WRAP) to Base64.encodeToString(iv, Base64.NO_WRAP)
            } finally {
                encrypted.fill(0)
                iv.fill(0)
            }
        } finally {
            clear.fill(0)
        }
    }

    private fun decrypt(cipherText: String, ivText: String): String {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingKey = keyStore.getKey(ALIAS, null) as? SecretKey
            ?: error("Voice Gateway encryption key is missing; refusing to replace it while encrypted settings still exist.")
        val iv = Base64.decode(ivText, Base64.NO_WRAP)
        val encrypted = Base64.decode(cipherText, Base64.NO_WRAP)
        return try {
            require(iv.size == 12 && encrypted.size >= 16) { "Encrypted Voice Gateway settings are invalid." }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, existingKey, GCMParameterSpec(128, iv))
            val clear = cipher.doFinal(encrypted)
            try {
                String(clear, Charsets.UTF_8)
            } finally {
                clear.fill(0)
            }
        } finally {
            iv.fill(0)
            encrypted.fill(0)
        }
    }

    fun get(context: Context): Config {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(PAYLOAD, null)
        val iv = prefs.getString(IV, null)
        if (encrypted == null && iv == null) return Config(DEFAULT_BASE_URL, "")
        if (encrypted == null || iv == null) {
            return Config("", "", "Encrypted Voice Gateway settings are incomplete. Re-enter the backend URL and token; existing data was preserved.")
        }
        return runCatching {
            val json = JSONObject(decrypt(encrypted, iv))
            val baseUrl = validateBaseUrl(json.optString("baseUrl").ifBlank { DEFAULT_BASE_URL })
            val token = json.optString("gatewayToken")
            if (token.isNotBlank()) validateGatewaySessionToken(token)
            Config(baseUrl, token)
        }.getOrElse { failure ->
            Config("", "", "Could not decrypt saved Voice Gateway settings: ${failure.localizedMessage ?: failure.javaClass.simpleName}. Re-enter the settings; existing encrypted data was preserved.")
        }
    }

    fun isConfigured(context: Context): Boolean {
        val config = get(context)
        return config.baseUrl.isNotBlank() && config.gatewayToken.isNotBlank()
    }

    fun save(context: Context, baseUrl: String, gatewayToken: String): Result<Unit> = runCatching {
        providerCache = null
        val url = validateBaseUrl(baseUrl)
        val secret = validateGatewaySessionToken(gatewayToken.trim())
        val (payload, iv) = encrypt(context, JSONObject().put("baseUrl", url).put("gatewayToken", secret).toString())
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PAYLOAD, payload).putString(IV, iv).commit()) {
            "Could not persist the encrypted Voice Gateway settings."
        }
    }

    /** Authenticates the owner with the shared username/password and stores only the short-lived signed session token. */
    fun login(context: Context, baseUrl: String, username: String, password: String): Result<Unit> = runCatching {
        // Validate the exact same trusted origin used by every later bearer-token request
        // before transmitting the account password; do not permit custom ports or local hosts.
        val url = validateBaseUrl(baseUrl)
        val user = username.trim()
        require(user.isNotBlank() && user.length <= 80 && user.none {
            Character.getType(it.code) == Character.CONTROL.toInt() ||
                Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Username must contain 1-80 safe characters" }
        require(password.length in 12..256 && password.none {
            Character.getType(it.code) == Character.CONTROL.toInt() ||
                Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Password must contain 12-256 characters without hidden controls" }
        val body = JSONObject().put("username", user).put("password", password)
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url("$url/api/auth/login").post(body).build()
        // Password authentication is not an AI request and must remain available even
        // when the user has disabled cloud-AI consent. Callers run this blocking request on IO.
        http.newCall(request).execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body)
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "Password login failed (HTTP ${response.code})." })
            }
            val token = JSONObject(raw).optString("token")
            validateGatewaySessionToken(token, minLength = 32)
            save(context, url, token).getOrThrow()
        }
    }

    fun clear(context: Context) {
        providerCache = null
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()) {
            "Could not clear the stored Voice Gateway settings."
        }
        // Also revoke the password-linked Firebase custom session used only for private
        // social-media storage. This does not require or create a Google/Gmail sign-in.
        runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().signOut() }
    }


    /** Checks relay health and authenticates the saved token against provider status. */
    fun testConnection(context: Context): String {
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        val config = get(context)
        require(config.readError == null) { config.readError ?: "Saved backend settings could not be read." }
        require(config.baseUrl.isNotBlank()) { "Backend URL is missing. Enter the HTTPS backend URL." }
        require(config.gatewayToken.isNotBlank()) { "Password session is missing. Sign in with the backend username and password first." }
        val base = config.baseUrl.trimEnd('/')
        val healthRequest = Request.Builder().url("$base/health").get().build()
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(healthRequest)) { activeCall -> activeCall.execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Backend health check failed (HTTP ${response.code}). Check the URL and deployment.")
            val health = JSONObject(BoundedHttpResponse.read(response.body))
            if (!health.optBoolean("ok")) throw IllegalStateException("Backend responded, but its health status is not OK.")
        }
        }
        val providerRequest = Request.Builder().url("$base/api/ai/providers")
            .header("Authorization", "Bearer ${config.gatewayToken}").get().build()
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(providerRequest)) { activeCall -> activeCall.execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body)
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                val reason = when (response.code) {
                    401 -> "Password session expired or was rejected (HTTP 401). Sign in again."
                    404 -> "Provider status endpoint not found (HTTP 404). The deployed backend version is outdated."
                    503 -> "Backend is reachable, but provider configuration is unavailable (HTTP 503). Add provider API keys to backend environment variables."
                    else -> message.ifBlank { "Provider status check failed (HTTP ${response.code})." }
                }
                throw IllegalStateException(reason)
            }
            val providers = JSONObject(raw).optJSONObject("providers")
                ?: throw IllegalStateException("Backend response is missing the providers object.")
            val active = listOf("gemini", "openai", "groq", "anthropic", "perplexity").filter { providers.optBoolean(it) }
            if (active.isEmpty()) return "Backend connected and token accepted, but no provider API keys are configured on the server."
            return "Backend connected. Password session accepted. Server providers ready: ${active.joinToString(", ")}."
        }
        }
    }

    /** Returns server-side provider keys configured on the HTTPS gateway; null means no gateway. */
    fun configuredProviders(context: Context): Set<String>? {
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        val config = get(context)
        require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
        if (config.baseUrl.isBlank() || config.gatewayToken.isBlank()) return null
        val now = SystemClock.elapsedRealtime()
        val fingerprint = tokenFingerprint(config.gatewayToken)
        val cached = providerCache
        val cacheAge = cached?.let { now - it.fetchedAt } ?: Long.MAX_VALUE
        if (cached != null && cached.baseUrl == config.baseUrl && cached.tokenFingerprint == fingerprint &&
            cacheAge in 0..30_000L) {
            return cached.providers
        }
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/ai/providers")
            .header("Authorization", "Bearer " + config.gatewayToken)
            .get().build()
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(request)) { activeCall -> activeCall.execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body)
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw GatewayRequestException(response.code, message.ifBlank { "Cloud provider status failed (HTTP " + response.code + ")." })
            }
            val catalog = parseProviderCatalog(raw)
            providerCache = ProviderCache(config.baseUrl, fingerprint, now, catalog.providers, catalog.models)
            return catalog.providers
        }
        }
    }

    /** Exact model selected by the authenticated gateway for a configured provider. */
    fun configuredModel(context: Context, provider: String): String? {
        val normalized = provider.trim().uppercase(Locale.ROOT)
        if (normalized !in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")) return null
        val configured = configuredProviders(context) ?: return null
        if (normalized !in configured) return null
        val config = get(context)
        val cache = providerCache ?: return null
        if (cache.baseUrl != config.baseUrl || cache.tokenFingerprint != tokenFingerprint(config.gatewayToken)) return null
        val key = if (normalized == "CLAUDE") "anthropic" else normalized.lowercase(Locale.ROOT)
        return cache.models[key]
    }

    /** Calls a server-side provider over authenticated HTTPS; null means it is not configured there. */
    /**
     * Serialize metered provider calls so concurrent council agents cannot all pass the
     * monthly preflight against the same stale spend total before usage is recorded.
     * The single in-flight request can still exceed the configured limit; its measured
     * usage is recorded and all subsequent calls are stopped.
     */
    @Synchronized
    fun executeAgent(
        context: Context,
        provider: String,
        role: String,
        systemInstruction: String,
        prompt: String
    ): AgentReply? {
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        val config = get(context)
        require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
        if (config.baseUrl.isBlank() || config.gatewayToken.isBlank()) return null
        val normalized = provider.uppercase(Locale.ROOT)
        if (normalized !in configuredProviders(context).orEmpty()) return null
        val model = configuredModel(context, normalized)
        if (`in`.shraddha.ai.future.CouncilCostBudget.settings(context).monthlyLimitUsd > 0.0) {
            require(!model.isNullOrBlank()) {
                "Monthly API budget is enabled, but the authenticated gateway did not expose an exact model for $normalized. The request was blocked before dispatch."
            }
        }
        `in`.shraddha.ai.future.CouncilCostBudget.ensureBudgetAllowsCall(context, normalized, model)
        val providerId = if (normalized == "CLAUDE") "anthropic" else normalized.lowercase(Locale.ROOT)
        val combinedPrompt = "You are the " + role.take(40) + " agent in Shraddha AI.\n" +
            systemInstruction.take(1800) + "\n\n" + prompt.take(10_000)
        require(combinedPrompt.length <= 12_000) { "Cloud agent prompt exceeds the gateway limit." }
        val body = JSONObject().put("provider", providerId).put("prompt", combinedPrompt)
            .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/chat")
            .header("Authorization", "Bearer " + config.gatewayToken)
            .post(body).build()
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(request)) { activeCall -> activeCall.execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body, 2 * 1024 * 1024)
            if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
                throw IllegalStateException("Online AI consent was revoked while the cloud request was running. The response was discarded.")
            }
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw GatewayRequestException(response.code, message.ifBlank { "Cloud agent request failed (HTTP " + response.code + ")." })
            }
            val json = JSONObject(raw)
            require(json.optString("provider").equals(providerId, true)) {
                "Cloud gateway returned a different provider than the assigned agent."
            }
            val answer = json.optString("answer").takeIf { it.isNotBlank() }
                ?: error("Cloud agent returned an empty response.")
            val usageJson = json.optJSONObject("usage")
            val inputTokens = usageJson?.takeIf { it.has("inputTokens") && !it.isNull("inputTokens") }?.optLong("inputTokens")?.takeIf { it >= 0L }
            val outputTokens = usageJson?.takeIf { it.has("outputTokens") && !it.isNull("outputTokens") }?.optLong("outputTokens")?.takeIf { it >= 0L }
            val model = json.optString("model").takeIf { it.isNotBlank() }
            val reply = AgentReply(answer, normalized, model, inputTokens, outputTokens)
            val usage = if (inputTokens != null && outputTokens != null && model != null) {
                runCatching { com.Lia.assistant.voice.ProviderTokenUsage(normalized, model, inputTokens, outputTokens) }.getOrNull()
            } else null
            if (usage == null) {
                `in`.shraddha.ai.future.CouncilCostBudget.stopIfUsageUnknown(context, normalized, model)
            } else {
                `in`.shraddha.ai.future.CouncilCostBudget.recordUsageAndEnforce(context, usage)
            }
            return reply
        }
        }
    }

    /** Requests a one-use, short-lived Gemini Live token. Must be called off the main thread. */
    fun fetchEphemeralToken(context: Context): String {
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.CouncilCostBudget.requireUsageCountersAvailable(context, "Gemini Live voice")
        val config = get(context)
        require(config.readError == null) { config.readError ?: "Voice Gateway settings could not be read." }
        require(config.baseUrl.isNotBlank() && config.gatewayToken.isNotBlank()) {
            "Set the secure HTTPS backend URL and gateway token in Settings."
        }
        val body = JSONObject().put("purpose", "voice").toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/ai/gemini-live-token")
            .header("Authorization", "Bearer ${config.gatewayToken}")
            .post(body).build()
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(request)) { activeCall -> activeCall.execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body)
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                throw IllegalStateException(message.ifBlank { "Gemini Live token request failed (HTTP ${response.code})" })
            }
            if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
                throw IllegalStateException("Online AI consent was revoked while requesting the Live token. The token was discarded.")
            }
            val token = JSONObject(raw).optString("token")
            require(token.startsWith("auth_tokens/")) { "Backend returned an invalid Gemini Live token." }
            return token
        }
        }
    }
}
