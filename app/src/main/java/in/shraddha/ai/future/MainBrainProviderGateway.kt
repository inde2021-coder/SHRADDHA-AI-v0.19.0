package `in`.shraddha.ai.future

import java.util.Locale

import android.content.Context
import com.Lia.assistant.data.ApiKeyStore
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.ProviderKeyStore
import com.Lia.assistant.voice.ChatReplyResult
import com.Lia.assistant.voice.ChatTurn
import com.Lia.assistant.voice.GeminiTextClient
import com.Lia.assistant.voice.MultiProviderChatClient
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.forge.SseParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import org.json.JSONArray
import org.json.JSONObject

/**
 * The sole provider dispatch boundary for Main Brain orchestrated work.
 * Provider credentials remain in their existing encrypted stores; this class never logs them.
 */
object MainBrainProviderGateway {
    private fun safeProviderText(value: String, maxLength: Int): String =
        value.filterNot { character ->
            val type = Character.getType(character.code)
            (type == Character.CONTROL.toInt() &&
                character !in charArrayOf('\n', '\r', '\t')) ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }.take(maxLength)

    private val providerOrder = listOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
    val supportedProviders: Set<String> = providerOrder.toSet()

    fun configuredProviders(context: Context, preferredProvider: String? = null): List<String> {
        if (!OnlineAiConsent.isAllowed(context)) return emptyList()
        val preferred = (preferredProvider
            ?: NovaPreferences.getString(context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI"))
            .uppercase(Locale.ROOT)
        require(preferred in supportedProviders) { "Unsupported preferred AI provider: $preferred" }
        // Keep fallback order stable across devices and runtime implementations.
        // Cloud-only keys are valid routes; provider secrets remain on the HTTPS backend.
        val cloudProviders = runCatching {
            VoiceGatewaySettings.configuredProviders(context).orEmpty()
        }.getOrDefault(emptyList())
        return (listOf(preferred) + providerOrder).distinct().filter { provider ->
            val localConfigured = runCatching {
                if (provider == "GEMINI") ApiKeyStore.getKey(context).isNotBlank()
                else ProviderKeyStore.has(context, provider)
            }.getOrDefault(false)
            localConfigured || provider in cloudProviders
        }.take(5)
    }

    /** Secure realtime Gemini Live token. This is Gemini-protocol-specific, not a text-provider failover route. */
    suspend fun fetchLiveVoiceToken(context: Context): String {
        OnlineAiConsent.requireAllowed(context)
        CouncilCostBudget.requireUsageCountersAvailable(context, "Gemini Live voice")
        return VoiceGatewaySettings.fetchEphemeralToken(context.applicationContext)
    }

    data class StreamingTextResult(val httpCode: Int, val text: String, val finishReason: String?)

    private fun readBoundedSseLine(reader: BufferedReader, maxChars: Int = 256_000): String? {
        val line = StringBuilder()
        while (true) {
            val next = reader.read()
            if (next < 0) return if (line.isEmpty()) null else line.toString()
            if (next == '\n'.code) return line.toString()
            if (next != '\r'.code) line.append(next.toChar())
            if (line.length > maxChars) throw java.io.IOException("Gemini stream event exceeded the safety limit.")
        }
    }

    /**
     * Gemini-specific SSE generation used by Website Forge. It intentionally does not rotate
     * across text providers because their streaming protocols and tool/output contracts differ.
     * API keys and endpoint policy stay inside this gateway.
     */
    fun streamGemini(
        context: Context,
        systemPrompt: String,
        onChunk: (String) -> Unit
    ): StreamingTextResult {
        if (!OnlineAiConsent.isAllowed(context)) return StreamingTextResult(403, "Online AI is disabled by the user.", null)
        if (systemPrompt.length > 32_000) return StreamingTextResult(413, "Prompt exceeded the safe size limit.", "INPUT_LIMIT")
        val safeSystemPrompt = safeProviderText(systemPrompt, 32_000)
        CouncilCostBudget.requireUsageCountersAvailable(context, "Streaming Gemini generation")
        // Prefer the already-authenticated server-side Gemini key for normal Forge briefs.
        // This keeps provider secrets on the backend and avoids requiring a second local key.
        if (safeSystemPrompt.length <= 10_000) {
            val cloud = runCatching {
                VoiceGatewaySettings.executeAgent(
                    context.applicationContext,
                    "GEMINI",
                    "Website Forge",
                    "Create a complete, original, responsive standalone HTML website. Return only the full HTML document without markdown fences.",
                    safeSystemPrompt
                )
            }.getOrElse {
                return StreamingTextResult(502, "", null)
            }
            if (cloud != null) {
                val answer = cloud.text
                if (answer.isBlank()) return StreamingTextResult(502, "", null)
                if (answer.length > 1_900_000) return StreamingTextResult(413, "", "OUTPUT_LIMIT")
                answer.chunked(512).forEach(onChunk)
                return StreamingTextResult(200, answer, "STOP")
            }
        }
        val apiKey = runCatching { ApiKeyStore.getKey(context.applicationContext) }
            .getOrElse { return StreamingTextResult(423, "Unlock the API-key vault in Settings before using the local GEMINI key.", null) }
        if (apiKey.isBlank()) return StreamingTextResult(400, "GEMINI API key is missing.", null)
        if (!apiKey.all { it.code in 0x21..0x7e }) return StreamingTextResult(400, "GEMINI API key contains invalid characters.", null)
        val model = runCatching {
            kotlinx.coroutines.runBlocking { GeminiTextClient.resolveModel(context.applicationContext, apiKey) }
        }.getOrElse { return StreamingTextResult(502, "Could not resolve the configured GEMINI model: " + safeBackgroundAgentError(it), null) }
        val modelEndpoint = if (model.startsWith("models/")) model else "models/$model"
        val url = "https://generativelanguage.googleapis.com/v1beta/$modelEndpoint:streamGenerateContent?alt=sse"
        val parts = JSONArray().put(JSONObject().put("text", safeSystemPrompt))
        val content = JSONObject().put("role", "user").put("parts", parts)
        val generationConfig = JSONObject()
        if (model.contains("2.5")) generationConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        val body = JSONObject()
            .put("contents", JSONArray().put(content))
            .put("generationConfig", generationConfig)
            .toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(url)
            .header("x-goog-api-key", apiKey)
            .post(body)
            .build()
        OnlineAiConsent.requireAllowed(context)
        val call = GeminiTextClient.internalHttpClient.newCall(request)
        OnlineAiRequestRegistry.execute(context, call) { activeCall -> activeCall.execute().use { response ->
            if (!response.isSuccessful) return StreamingTextResult(response.code, "", null)
            val input = response.body?.byteStream()
                ?: return StreamingTextResult(response.code, "", null)
            val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
            val accumulated = StringBuilder()
            var finishReason: String? = null
            var totalStreamChars = 0
            var lineCount = 0
            var line: String? = readBoundedSseLine(reader)
            while (line != null) {
                totalStreamChars += line.length
                lineCount++
                if (totalStreamChars > 1_000_000 || lineCount > 50_000) {
                    call.cancel()
                    return StreamingTextResult(413, accumulated.toString(), "STREAM_LIMIT")
                }
                if (!OnlineAiConsent.isAllowed(context)) {
                    call.cancel()
                    return StreamingTextResult(403, accumulated.toString(), "CONSENT_REVOKED")
                }
                val trimmed = line.trim()
                if (trimmed.startsWith("data:")) {
                    val data = trimmed.substring(5).trim()
                    SseParser.extractFinishReason(data)?.let { finishReason = it }
                    SseParser.extractText(data)?.takeIf { it.isNotEmpty() }?.let { chunk ->
                        if (accumulated.length + chunk.length > 64_000) {
                            call.cancel()
                            return StreamingTextResult(413, accumulated.toString(), "OUTPUT_LIMIT")
                        }
                        accumulated.append(chunk)
                        onChunk(chunk)
                    }
                    SseParser.extractError(data)?.let { error(safeBackgroundAgentError(IllegalStateException(it))) }
                }
                line = readBoundedSseLine(reader)
            }
            return StreamingTextResult(response.code, accumulated.toString(), finishReason)
        } }
    }

    /**
     * Main request entry point. If the selected provider is in the user's explicit
     * free-tier allow-list, transient failures may rotate through only that allow-list.
     * Otherwise this remains a single-provider request.
     */
    fun reply(
        context: Context,
        providerName: String,
        systemInstruction: String,
        history: List<ChatTurn>
    ): ChatReplyResult {
        val requested = providerName.trim().uppercase(Locale.ROOT)
        if (requested !in supportedProviders) return ChatReplyResult.Error("Unsupported AI provider: $requested")
        val eligible = freeFailoverProviders(context)
        val ordered = orderFreeProviderCandidates(requested, eligible)
        if (ordered.size > 1) {
            return replyWithFreeFailover(context, ordered, systemInstruction, history)
        }
        return replySingle(context, providerName, systemInstruction, history)
    }

    private fun replySingle(
        context: Context,
        providerName: String,
        systemInstruction: String,
        history: List<ChatTurn>
    ): ChatReplyResult {
        if (!OnlineAiConsent.isAllowed(context)) return ChatReplyResult.Error("Online AI is disabled. Your content was not sent to a provider.")
        val provider = providerName.trim().uppercase(Locale.ROOT)
        if (provider !in supportedProviders) return ChatReplyResult.Error("Unsupported AI provider: $provider")
        if (history.isEmpty()) return ChatReplyResult.Error("No conversation history provided.")
        runCatching { CouncilCostBudget.ensureBudgetAllowsCall(context, provider) }
            .onFailure { return ChatReplyResult.Error(safeBackgroundAgentError(it)) }
        val boundedHistory = history.takeLast(40).map { it.copy(text = safeProviderText(it.text, 8_000)) }
        val boundedInstruction = safeProviderText(systemInstruction, 8_000)
        // Hybrid routing: use the authenticated HTTPS agent when this provider is configured there.
        // A failed configured cloud route is surfaced; it is not silently retried against a
        // different provider or billed to a second local API key.
        val historyPrompt = boundedHistory.joinToString("\n\n") { turn ->
            (if (turn.isUser) "User: " else "Assistant: ") + turn.text
        }.take(12_000)
        val cloud = runCatching {
            VoiceGatewaySettings.executeAgent(context, provider, "Main Brain", boundedInstruction, historyPrompt)
        }.getOrElse { return ChatReplyResult.Error("Cloud " + provider + " agent failed: " + safeBackgroundAgentError(it)) }
        if (cloud != null) {
            if (!OnlineAiConsent.isAllowed(context)) return ChatReplyResult.Error("Online AI consent was revoked. The response was discarded.")
            val usage = if (cloud.inputTokens != null && cloud.outputTokens != null && !cloud.model.isNullOrBlank()) {
                runCatching { com.Lia.assistant.voice.ProviderTokenUsage(provider, cloud.model, cloud.inputTokens, cloud.outputTokens) }.getOrNull()
            } else null
            accountProviderUsage(context, provider, usage, cloud.model)?.let { failure ->
                return ChatReplyResult.Error(failure)
            }
            return ChatReplyResult.Success(cloud.text, usage)
        }
        // Direct device API keys are an explicit fallback only when the gateway has no key for this provider.
        val directResult = if (provider == "GEMINI") {
            val key = runCatching { ApiKeyStore.getKey(context) }.getOrElse {
                return ChatReplyResult.Error("Could not read the encrypted GEMINI API key: " + safeBackgroundAgentError(it))
            }
            if (key.isBlank()) ChatReplyResult.Error("GEMINI API key is missing.")
            else if (!key.all { it.code in 0x21..0x7e }) ChatReplyResult.Error("GEMINI API key contains invalid characters.")
            else GeminiTextClient.reply(context.applicationContext, key, boundedInstruction, boundedHistory)
        } else {
            MultiProviderChatClient.reply(context, provider, boundedInstruction, boundedHistory)
        }
        if (!OnlineAiConsent.isAllowed(context)) return ChatReplyResult.Error("Online AI consent was revoked. The response was discarded.")
        // GeminiTextClient and MultiProviderChatClient account their direct responses
        // at the point where exact provider/model usage is available. Do not count them twice.
        return directResult
    }

    /** Apply the same monthly hard-stop to gateway and direct device-key provider responses. */
    private fun accountProviderUsage(
        context: Context,
        provider: String,
        usage: com.Lia.assistant.voice.ProviderTokenUsage?,
        model: String?
    ): String? = runCatching {
        if (usage == null) {
            CouncilCostBudget.stopIfUsageUnknown(context, provider, model)
        } else {
            CouncilCostBudget.recordUsageAndEnforce(context, usage)
        }
    }.exceptionOrNull()?.let(::safeBackgroundAgentError)

    internal fun isCurrentProviderSelected(
        currentProvider: String,
        selectedProviders: List<String>
    ): Boolean {
        val selected = selectedProviders.map { it.trim().uppercase(Locale.ROOT) }.filter { it in supportedProviders }.toSet()
        return currentProvider.trim().uppercase(Locale.ROOT) in selected
    }

    internal fun orderFreeProviderCandidates(
        requestedProvider: String,
        eligibleFreeProviders: List<String>
    ): List<String> {
        val selected = eligibleFreeProviders.map { it.trim().uppercase(Locale.ROOT) }
            .filter { it in supportedProviders }.toSet()
        val requested = requestedProvider.trim().uppercase(Locale.ROOT)
        if (requested !in selected) return emptyList()
        return listOf(requested) + providerOrder.filter { it in selected && it != requested }
    }

    private const val ROUTING_PREFS = "shraddha_free_provider_routing"
    private const val FREE_PROVIDER_KEY = "explicit_free_providers"

    /** Persist only providers the user has personally verified as free-tier eligible. */
    fun setFreeFailoverProviders(context: Context, providers: List<String>): Boolean {
        val normalized = providers.map { it.trim().uppercase(Locale.ROOT) }.distinct()
        require(normalized.all { it in supportedProviders }) { "Unsupported provider in free-tier selection." }
        return context.applicationContext.getSharedPreferences(ROUTING_PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(FREE_PROVIDER_KEY, normalized.toSet()).commit()
    }

    fun freeFailoverProviders(context: Context): List<String> {
        if (!OnlineAiConsent.isAllowed(context)) return emptyList()
        val selected = context.applicationContext.getSharedPreferences(ROUTING_PREFS, Context.MODE_PRIVATE)
            .getStringSet(FREE_PROVIDER_KEY, emptySet()).orEmpty()
        val currentProvider = NovaPreferences.getString(
            context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI"
        ).trim().uppercase(Locale.ROOT)
        // Keep Settings' promise consistent across Chat and Agent Council: failover stays
        // completely disabled unless the app's current provider is in the verified allow-list.
        if (!isCurrentProviderSelected(currentProvider, selected.toList())) return emptyList()
        val configured = runCatching { configuredProviders(context).toSet() }.getOrDefault(emptySet())
        return providerOrder.filter { it in selected && it in configured }
    }

    /** Uses the user's saved allow-list and still requires the requested provider to be selected. */
    fun replyWithConfiguredFreeFailover(
        context: Context,
        requestedProvider: String,
        systemInstruction: String,
        history: List<ChatTurn>
    ): ChatReplyResult {
        val candidates = orderFreeProviderCandidates(requestedProvider, freeFailoverProviders(context))
        if (candidates.isEmpty()) {
            return ChatReplyResult.Error("Select the current AI Provider in the verified Free API allow-list before enabling failover.")
        }
        return replyWithFreeFailover(context, candidates, systemInstruction, history)
    }

    /**
     * Attempts only providers explicitly supplied by the caller as free-tier eligible.
     * This method does not infer pricing from a saved API key or from provider availability.
     * The caller must build the list from the user's free-tier/quota settings.
     */
    private fun replyWithFreeFailover(
        context: Context,
        eligibleFreeProviders: List<String>,
        systemInstruction: String,
        history: List<ChatTurn>
    ): ChatReplyResult {
        if (!OnlineAiConsent.isAllowed(context)) {
            return ChatReplyResult.Error("Online AI is disabled. Your content was not sent to a provider.")
        }
        val configured = runCatching { configuredProviders(context).toSet() }.getOrElse {
            return ChatReplyResult.Error("Could not read configured AI providers: ${safeBackgroundAgentError(it)}")
        }
        val candidates = eligibleFreeProviders.map { it.trim().uppercase(Locale.ROOT) }
            .filter { it in supportedProviders && it in configured }
            .distinct()
            .take(5)
        if (candidates.isEmpty()) {
            return ChatReplyResult.Error("No explicitly eligible free AI provider is configured.")
        }
        var lastFailure: ChatReplyResult.Error? = null
        for ((index, provider) in candidates.withIndex()) {
            if (!OnlineAiConsent.isAllowed(context)) {
                return ChatReplyResult.Error("Online AI consent was revoked. The response was discarded.")
            }
            when (val result = replySingle(context, provider, systemInstruction, history)) {
                is ChatReplyResult.Success -> return result
                is ChatReplyResult.Error -> {
                    lastFailure = result
                    // Never rotate on invalid credentials, permission/consent errors,
                    // budget blocks, or malformed requests. Retry only transient failures.
                    if (!isTransientProviderFailure(result.message) || index == candidates.lastIndex) {
                        return result
                    }
                }
            }
        }
        return lastFailure ?: ChatReplyResult.Error("No eligible free provider completed the request.")
    }

    internal fun isTransientProviderFailure(message: String): Boolean {
        val value = message.lowercase(Locale.ROOT)
        if (listOf(
                "401", "403", "400", "402", "invalid api key", "api key not valid", "api_key_invalid",
                "invalid credential", "authentication failed", "unauthorized", "forbidden", "permission denied",
                "invalid_argument", "invalid request", "bad request", "unsupported model",
                "consent", "budget", "quota", "resource_exhausted", "insufficient_quota", "billing", "payment required", "monthly api budget", "out of credits", "credit balance"
            ).any { it in value }) {
            return false
        }
        return listOf(
            "408", "425", "429", "500", "502", "503", "504",
            "timeout", "timed out", "sockettimeoutexception", "eofexception", "network", "connection",
            "connection refused", "connection aborted", "connection reset by peer", "temporarily",
            "service unavailable", "gateway timeout", "bad gateway", "internal server error",
            "unknownhostexception", "unknown host", "unable to resolve host", "dns lookup",
            "temporary failure in name resolution", "socketexception", "try again"
        ).any { it in value }
    }

    fun complete(context: Context, providerName: String, systemInstruction: String, prompt: String): String {
        OnlineAiConsent.requireAllowed(context)
        return when (val result = reply(
            context, providerName, systemInstruction,
            listOf(ChatTurn(true, prompt.take(8_000)))
        )) {
            is ChatReplyResult.Success -> result.text
            is ChatReplyResult.Error -> error("${providerName} provider error: ${result.message}")
        }
    }

    /** Returns provider text and any token counters explicitly reported by the provider. */
    fun completeWithUsage(
        context: Context,
        providerName: String,
        systemInstruction: String,
        prompt: String
    ): Pair<String, com.Lia.assistant.voice.ProviderTokenUsage?> {
        OnlineAiConsent.requireAllowed(context)
        return when (val result = reply(
            context, providerName, systemInstruction,
            listOf(ChatTurn(true, prompt.take(8_000)))
        )) {
            is ChatReplyResult.Success -> result.text to result.tokenUsage
            is ChatReplyResult.Error -> error("${providerName} provider error: ${result.message}")
        }
    }

}
