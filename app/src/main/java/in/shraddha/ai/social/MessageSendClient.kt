package `in`.shraddha.ai.social

import android.content.Context
import com.Lia.assistant.data.VoiceGatewaySettings
import com.google.firebase.auth.FirebaseAuth
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Gateway client for explicitly confirmed SMS and WhatsApp sends. */
object MessageSendClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun fingerprint(channel: String, recipient: String, message: String): String {
        val canonical = listOf(channel, recipient, message).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun stableRequestId(context: Context, digest: String): String {
        val prefs = context.getSharedPreferences("message_send_replay_guard", Context.MODE_PRIVATE)
        val key = "request_$digest"
        synchronized(MessageSendClient) {
            prefs.getString(key, null)?.let { return it }
            val id = UUID.randomUUID().toString().replace("-", "")
            check(prefs.edit().putString(key, id).commit()) {
                "Could not save the message request ID safely; no message was sent."
            }
            return id
        }
    }

    suspend fun send(
        context: Context,
        channel: String,
        recipient: String,
        message: String,
        exactPreviewConfirmed: Boolean
    ): JSONObject {
        require(exactPreviewConfirmed) { "Review and explicitly confirm the exact recipient and message before sending." }
        require(channel in setOf("sms", "whatsapp")) { "Choose SMS or WhatsApp." }
        val to = recipient.trim()
        require(to.matches(Regex("^\\+[1-9][0-9]{7,14}$"))) { "Recipient must use international E.164 format, for example +919876543210." }
        require(message.isNotBlank() && message.length <= 4000 &&
            message.none { it.code < 0x20 && it !in listOf('\n', '\r', '\t') }) {
            "Message must contain 1-4000 safe characters."
        }
        val config = VoiceGatewaySettings.get(context)
        require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
        require(config.baseUrl.startsWith("https://") && config.gatewayToken.isNotBlank()) {
            "Configure the secure HTTPS gateway and token in Settings."
        }
        val user = FirebaseAuth.getInstance().currentUser
            ?: error("Sign in with the authorized Shraddha owner account before sending messages.")
        val firebaseIdToken = user.getIdToken(false).await().token
            ?: error("Could not obtain the signed-in owner's Firebase identity token.")
        val digest = fingerprint(channel, to, message)
        val requestId = stableRequestId(context, digest)
        return withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("channel", channel)
                .put("to", to)
                .put("text", message)
                .put("preview", message)
                .put("confirmed", true)
                .put("requestId", requestId)
            val request = Request.Builder()
                .url(config.baseUrl.trimEnd('/') + "/api/messages/send")
                .header("Authorization", "Bearer " + config.gatewayToken)
                .header("X-Firebase-ID-Token", firebaseIdToken)
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrElse {
                    error("Messaging gateway returned invalid JSON. Keep this request ID and check provider status before retrying.")
                }
                if (!response.isSuccessful) {
                    val messageText = json.optString("error").ifBlank { "Message send failed (HTTP ${response.code})." }
                    throw MessageSendException(messageText, response.code, json.optBoolean("duplicate") || response.code == 502)
                }
                check(json.optBoolean("ok")) { "Messaging provider did not confirm acceptance." }
                check(context.getSharedPreferences("message_send_replay_guard", Context.MODE_PRIVATE)
                    .edit().remove("request_$digest").commit()) {
                    "Provider accepted the message, but the local replay key could not be cleared. Do not create a new request."
                }
                json
            }
        }
    }
}

class MessageSendException(message: String, val statusCode: Int, val requiresManualReview: Boolean) :
    java.io.IOException(message)
