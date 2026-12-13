package `in`.shraddha.ai.plugins

import android.content.Context
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.data.BoundedHttpResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object PluginGatewayClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        // Never forward the password-session bearer token to a redirect target.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun verify(context: Context, manifest: JSONObject): JSONObject = post(context, "/api/plugins/verify", manifest)

    fun authorize(context: Context, manifest: JSONObject, actionIndex: Int): JSONObject =
        post(context, "/api/plugins/execute", JSONObject().put("manifest", manifest)
            .put("actionIndex", actionIndex).put("confirmed", true))

    private fun post(context: Context, path: String, payload: JSONObject): JSONObject {
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        val config = VoiceGatewaySettings.get(context)
        require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
        require(config.gatewayToken.isNotBlank()) {
            "Configure the secure HTTPS gateway token in Settings first."
        }
        val baseUri = runCatching { java.net.URI(config.baseUrl.trim()) }
            .getOrElse { error("Gateway URL is invalid.") }
        val gatewayHost = baseUri.host?.lowercase(java.util.Locale.ROOT)?.removeSuffix(".").orEmpty()
        val numericAddressHost = Regex("(?i)^(?:(?:0x[0-9a-f]+|[0-9]+))(?:\\\\.(?:0x[0-9a-f]+|[0-9]+))*$").matches(gatewayHost)
        require(baseUri.scheme.equals("https", true) && gatewayHost.contains('.') &&
            gatewayHost != "localhost" && !gatewayHost.endsWith(".localhost") &&
            !gatewayHost.endsWith(".local") && !gatewayHost.endsWith(".internal") &&
            !numericAddressHost && !gatewayHost.contains(':') &&
            baseUri.port in setOf(-1, 443) && baseUri.rawUserInfo == null &&
            baseUri.rawQuery == null && baseUri.rawFragment == null) {
            "Gateway must use a public HTTPS host without credentials, local addresses, custom ports, query or fragment."
        }
        val payloadJson = payload.toString()
        require(payloadJson.toByteArray(Charsets.UTF_8).size <= 32 * 1024) {
            "Plugin gateway request exceeds the 32 KiB limit."
        }
        val endpoint = baseUri.toString().trimEnd('/') + path
        val request = Request.Builder().url(endpoint)
            .header("Authorization", "Bearer " + config.gatewayToken)
            .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        `in`.shraddha.ai.future.OnlineAiConsent.requireAllowed(context)
        `in`.shraddha.ai.future.OnlineAiRequestRegistry.execute(context, http.newCall(request)) { activeCall -> activeCall.execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body, 64 * 1024)
            if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
                throw IllegalStateException("Online AI consent was revoked while the plugin request was running. The response was discarded.")
            }
            val json = runCatching { JSONObject(raw) }.getOrElse { error("Gateway returned invalid JSON.") }
            if (!response.isSuccessful) error(json.optString("error").ifBlank { "Plugin gateway failed (HTTP ${response.code})." })
            return json
        }
        }
    }
}
