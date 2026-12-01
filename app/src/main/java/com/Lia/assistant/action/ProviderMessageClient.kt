package com.Lia.assistant.action

import android.content.Context
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.data.BoundedHttpResponse
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Server-side Twilio relay. Provider credentials never leave the backend. */
object ProviderMessageClient {
    data class Receipt(val provider: String, val messageId: String, val status: String)
    data class SendFailure(
        val httpStatus: Int,
        val duplicate: Boolean,
        val reason: String,
        override val message: String
    ) : Exception(message) {
        val requiresManualReview: Boolean
            get() = duplicate || httpStatus == 502 || reason == "provider_outcome_unknown"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    data class DeliveryStatus(
        val state: String,
        val providerStatus: String,
        val providerErrorCode: String,
        val updatedAt: Long
    )

    suspend fun getStatus(context: Context, requestId: String): Result<DeliveryStatus> = withContext(Dispatchers.IO) {
        runCatching {
            require(Regex("^[A-Za-z0-9_-]{16,80}$").matches(requestId)) { "Invalid message request ID." }
            val config = VoiceGatewaySettings.get(context.applicationContext)
            require(config.readError == null && config.baseUrl.startsWith("https://") && config.gatewayToken.isNotBlank()) {
                "Secure messaging gateway is not configured."
            }
            val owner = FirebaseAuth.getInstance().currentUser
                ?: error("Sign in with the authorized owner account to check delivery status.")
            val idToken = owner.getIdToken(false).await().token
                ?: error("Could not obtain Firebase owner identity token.")
            val payload = JSONObject().put("requestId", requestId).toString()
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(config.baseUrl.trimEnd('/') + "/api/messages/status")
                .header("Authorization", "Bearer " + config.gatewayToken)
                .header("X-Firebase-ID-Token", idToken)
                .post(payload)
                .build()
            client.newCall(request).execute().use { response ->
                val body = runCatching { JSONObject(BoundedHttpResponse.read(response.body)) }.getOrElse { JSONObject() }
                check(response.isSuccessful && body.optBoolean("ok")) {
                    body.optString("error").ifBlank { "Could not retrieve message status (HTTP " + response.code + ")." }
                }
                DeliveryStatus(
                    state = body.optString("state"),
                    providerStatus = body.optString("providerStatus"),
                    providerErrorCode = body.optString("providerErrorCode"),
                    updatedAt = body.optLong("updatedAt")
                )
            }
        }
    }

    suspend fun send(
        context: Context,
        channel: String,
        recipientE164: String,
        exactMessage: String,
        requestId: String,
        approval: MessageSendApproval
    ): Result<Receipt> = withContext(Dispatchers.IO) {
        runCatching {
            require(channel == "sms" || channel == "whatsapp") { "Unsupported message channel." }
            require(Regex("^\\+[1-9]\\d{7,14}$").matches(recipientE164)) {
                "Recipient must be an international E.164 phone number."
            }
            require(exactMessage.isNotBlank() && exactMessage.length <= 4000) { "Message length is invalid." }
            require(Regex("^[A-Za-z0-9_-]{16,80}$").matches(requestId)) { "Message request ID is invalid." }
            val config = VoiceGatewaySettings.get(context.applicationContext)
            require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
            require(config.baseUrl.startsWith("https://") && config.gatewayToken.isNotBlank()) {
                "Configure a secure HTTPS Voice Gateway to use provider-based messaging."
            }
            val owner = FirebaseAuth.getInstance().currentUser
                ?: error("Sign in with the authorized Shraddha owner account before sending messages.")
            val firebaseIdToken = owner.getIdToken(false).await().token
                ?: error("Could not obtain the signed-in owner's Firebase identity token.")
            require(approval.consume(channel, recipientE164, exactMessage, requestId, System.currentTimeMillis())) {
                "A fresh, exact, one-time user confirmation is required for this recipient and message."
            }
            val payload = JSONObject()
                .put("channel", channel)
                .put("to", recipientE164)
                .put("text", exactMessage)
                .put("preview", exactMessage)
                .put("confirmed", true)
                .put("requestId", requestId)
                .toString()
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(config.baseUrl.trimEnd('/') + "/api/messages/send")
                .header("Authorization", "Bearer ${config.gatewayToken}")
                .header("X-Firebase-ID-Token", firebaseIdToken)
                .post(payload)
                .build()
            val response = try {
                client.newCall(request).execute()
            } catch (error: java.io.IOException) {
                throw SendFailure(502, true, "provider_outcome_unknown",
                    "Network outcome is unknown. Check provider status before attempting another send.")
            }
            response.use {
                val raw = try { BoundedHttpResponse.read(it.body) } catch (_: java.io.IOException) {
                    throw SendFailure(502, true, "provider_outcome_unknown", "Message submission response could not be safely read. Check provider status before retrying.")
                }
                val body = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                if (!it.isSuccessful || !body.optBoolean("ok")) {
                    throw SendFailure(
                        httpStatus = it.code,
                        duplicate = body.optBoolean("duplicate"),
                        reason = body.optString("reason"),
                        message = body.optString("error").ifBlank { "Provider send failed (HTTP " + it.code + ")." }
                    )
                }
                require(body.optString("recipient") == recipientE164 && body.optString("channel") == channel) {
                    "Provider receipt does not match the approved recipient and channel."
                }
                Receipt(
                    provider = body.optString("provider"),
                    messageId = body.optString("messageId"),
                    status = body.optString("providerStatus")
                )
            }
        }
    }
}
