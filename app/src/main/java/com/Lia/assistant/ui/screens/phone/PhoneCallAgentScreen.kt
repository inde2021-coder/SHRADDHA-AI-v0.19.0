package com.Lia.assistant.ui.screens.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.EdesyCallAgentClient
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.VoiceGatewaySettings
import `in`.shraddha.ai.future.safeBackgroundAgentError
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun PhoneCallAgentScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val assistantName = NovaPreferences.getString(context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME).trim().ifBlank { AssistantBrand.FULL_NAME }
    val scope = rememberCoroutineScope()
    var savedGateway by remember { mutableStateOf(VoiceGatewaySettings.get(context)) }
    var loading by remember { mutableStateOf(false) }
    var resultText by remember {
        mutableStateOf(savedGateway.readError ?: "Backend readiness has not been checked yet.")
    }
    var callRows by remember { mutableStateOf(emptyList<String>()) }

    fun safeDisplay(value: String?, maxLength: Int): String =
        value.orEmpty().filterNot { character ->
            character.isISOControl() ||
                (Character.getType(character.code) == Character.FORMAT.toInt() &&
                    character.code !in setOf(0x200C, 0x200D))
        }.trim().take(maxLength)

    fun runRequest(request: suspend () -> JSONObject, onSuccess: (JSONObject) -> Unit) {
        if (loading) return
        scope.launch {
            loading = true
            try {
                onSuccess(request())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                resultText = safeBackgroundAgentError(error)
            } finally {
                loading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().nightSky()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = "PHONE CALL AGENT",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .size(68.dp)
                        .background(
                            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(colors.accent.copy(alpha = 0.9f), colors.accent.copy(alpha = 0.35f))
                            ),
                            shape = androidx.compose.foundation.shape.CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(30.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("$assistantName Phone Agent", color = colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("LIVE CALL CONTROL CENTER", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text(
                        if (savedGateway.baseUrl.isNotBlank() && savedGateway.gatewayToken.isNotBlank()) "Password-only backend session is available"
                        else "Secure gateway setup required",
                        color = colors.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = colors.accent)
                    Text("INBOUND AI CALL ROUTING", color = colors.textPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp), fontSize = 13.sp)
                }
                Text(
                    "Caller पहले आपके Jio SIM पर ring करेगा. जवाब न देने पर carrier call को Edesy DID पर forward करेगा, जहाँ $assistantName बातचीत संभालेगी. यह Android द्वारा SIM audio intercept नहीं करता.",
                    color = colors.textSecondary, fontSize = 13.sp
                )
                Text(
                    "पहले Edesy DID और inbound Media Stream configure करें. Two-way call test सफल होने से पहले Jio forwarding चालू न करें.",
                    color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("01  •  PASSWORD-ONLY BACKEND SESSION", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                Text(
                    if (savedGateway.readError != null) savedGateway.readError.orEmpty()
                    else if (savedGateway.gatewayToken.isNotBlank()) "Secure Voice Backend password session is available."
                    else "पहले Settings → Secure Voice Backend में username और password से login करें। Gmail login या अलग gateway token की जरूरत नहीं है।",
                    color = colors.textSecondary, fontSize = 12.sp
                )
                Text("Backend: ${savedGateway.baseUrl}", color = colors.textSecondary, fontSize = 11.sp)
                NovaButton(
                    text = "Reload Saved Password Session",
                    onClick = {
                        if (!loading) scope.launch {
                            loading = true
                            try {
                                savedGateway = withContext(Dispatchers.IO) { VoiceGatewaySettings.get(context) }
                                resultText = savedGateway.readError ?: "Password session settings refreshed."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                resultText = safeBackgroundAgentError(error)
                            } finally {
                                loading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("02  •  LIVE AUDIO READINESS", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                Text(resultText, color = colors.textSecondary, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(text = "Check Readiness", onClick = {
                        runRequest({ EdesyCallAgentClient.status(context) }) { body ->
                            val missing = body.optJSONArray("missing")
                            val missingText = (0 until (missing?.length() ?: 0)).mapNotNull {
                                missing?.optString(it)?.let { value -> safeDisplay(value, 80) }?.takeIf { it.isNotBlank() }
                            }
                            resultText = buildString {
                                append("Provider configured: ").append(body.optBoolean("configured"))
                                append("\nBackend configuration ready: ").append(body.optBoolean("preflightReady"))
                                append("\nExternal Edesy stream test verified: ").append(body.optBoolean("externalStreamTestVerified"))
                                append("\nAI name: ").append(assistantName)
                                val history = body.optJSONObject("callHistory")
                                append("\nEncrypted durable call history: ").append(if (history?.optBoolean("durable") == true) "READY" else "not configured")
                                val historyMissing = history?.optJSONArray("missing")
                                if (historyMissing != null && historyMissing.length() > 0) append("\nCall-history secrets missing: ").append((0 until historyMissing.length()).joinToString(", ") { safeDisplay(historyMissing.optString(it), 80) })
                                val historyError = safeDisplay(history?.optString("error"), 240)
                                if (historyError.isNotBlank()) append("\nCall-history error: ").append(historyError)
                                if (missingText.isNotEmpty()) append("\nMissing provider config: ").append(missingText.joinToString(", "))
                                append("\n").append(safeDisplay(body.optString("note"), 500))
                            }
                        }
                    }, modifier = Modifier.weight(1f), enabled = !loading)
                    NovaButton(text = "Run Preflight", onClick = {
                        runRequest({ EdesyCallAgentClient.preflight(context) }) { body ->
                            resultText = buildString {
                                append("Backend configuration preflight: ")
                                    .append(if (body.optBoolean("ok")) "PASS" else "NOT READY")
                                append("\nExternal Edesy stream test verified: ")
                                    .append(body.optBoolean("externalStreamTestVerified"))
                                append("\n").append(safeDisplay(body.optString("note"), 500))
                                val missing = body.optJSONArray("missing")
                                if (missing != null && missing.length() > 0) {
                                    append("\nMissing: ").append((0 until missing.length()).joinToString(", ") { safeDisplay(missing.optString(it), 80) })
                                }
                            }
                        }
                    }, modifier = Modifier.weight(1f), enabled = !loading)
                }
                NovaButton(text = "Refresh Call History", onClick = {
                    runRequest({ EdesyCallAgentClient.calls(context) }) { body ->
                        val calls = body.optJSONArray("calls")
                        callRows = (0 until minOf(calls?.length() ?: 0, 50)).mapNotNull { index ->
                            val item = calls?.optJSONObject(index) ?: return@mapNotNull null
                            buildString {
                                append(safeDisplay(item.optString("startedAt", "Time unavailable"), 64).ifBlank { "Time unavailable" })
                                append(" • ").append(safeDisplay(item.optString("caller", "Unknown caller"), 80).ifBlank { "Unknown caller" })
                                append(" • ").append(safeDisplay(item.optString("status", "unknown"), 40).ifBlank { "unknown" })
                                val transcript = item.optJSONArray("transcript")
                                append(" • Transcript: ").append(minOf(transcript?.length() ?: 0, 10_000)).append(" lines")
                                val summary = safeDisplay(item.optString("summary"), 500)
                                if (summary.isNotBlank()) append("\\nSummary: ").append(summary)
                            }
                        }
                        val warning = safeDisplay(body.optString("warning"), 240)
                        resultText = "Loaded ${callRows.size} recent call record(s). Storage: ${if (body.optBoolean("durable")) "encrypted Firestore" else "not durable / unavailable"}." +
                            if (warning.isNotBlank()) "\\n$warning" else ""
                    }
                }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY, enabled = !loading)
                if (loading) Text("Connecting securely…", color = colors.accent, fontSize = 12.sp)
            }
        }

        if (callRows.isNotEmpty()) {
            NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("03  •  RECENT AI CALLS", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                    callRows.forEach { Text(it, color = colors.textSecondary, fontSize = 12.sp) }
                }
            }
        }

        Text(
            "Safety: forwarding is controlled by Jio, not this app. Keep unconditional forwarding off. First test the Edesy number directly, including two-way audio and hang-up, then ask Jio to enable no-answer forwarding with a ring delay.",
            color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 24.dp)
        )
    }
}
