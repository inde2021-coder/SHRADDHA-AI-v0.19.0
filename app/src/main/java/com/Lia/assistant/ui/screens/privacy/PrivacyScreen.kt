package com.Lia.assistant.ui.screens.privacy

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.voice.VoiceForegroundService
import com.Lia.assistant.voice.VoiceSessionManager
import com.Lia.assistant.voice.MobileSpeechOutput
import `in`.shraddha.ai.future.OnlineAiRequestRegistry
import `in`.shraddha.ai.future.BackgroundTaskQueue
import `in`.shraddha.ai.future.LocalAuditTrail
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.brain.HomeAssistantGateway
import `in`.shraddha.ai.brain.MqttHomeAssistantBridge
import `in`.shraddha.ai.link.ShraddhaWebRtcVoiceCallEngine
import com.Lia.assistant.phone.PeerCallForegroundService
import `in`.shraddha.ai.screen.ScreenShareService
import `in`.shraddha.ai.vision.LiveEyesCameraService
import `in`.shraddha.ai.vision.RemoteCameraService
import `in`.shraddha.ai.phone.ShraddhaInCallService
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.social.SocialPublishingClient
import `in`.shraddha.ai.social.YouTubeVideoPublisher
import `in`.shraddha.ai.operator.OperatorEngine

@Composable
fun PrivacyScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    var showStopConfirmation by remember { mutableStateOf(false) }
    var actionStatus by remember { mutableStateOf("") }

    fun stopAllLocalSessions() {
        val failures = mutableListOf<String>()
        fun stop(label: String, action: () -> Unit) {
            runCatching(action).onFailure { failures += label }
        }
        // An exception in one subsystem must never prevent the remaining emergency-stop
        // actions from running.
        stop("voice session") { VoiceSessionManager.stop() }
        stop("one-time sensitive field entry") { ShraddhaAccessibilityService.cancelPendingSensitiveFieldEntry() }
        stop("local Operator actions") { OperatorEngine.emergencyStopAll() }
        stop("speech output") { MobileSpeechOutput.stop() }
        stop("online AI requests") { OnlineAiRequestRegistry.cancelAll() }
        // DeviceLinkManager owns a separate call registry for Visual Lens and Live Eyes cloud requests.
        stop("paired-device and vision AI requests") { DeviceLinkManager.cancelAiRequests() }
        stop("background agents") { BackgroundTaskQueue.cancelAll(context) }
        stop("Website Forge build") { ForgeController.cancel() }
        stop("voice service") { context.stopService(Intent(context, VoiceForegroundService::class.java)) }
        stop("Live Eyes camera") { context.stopService(Intent(context, LiveEyesCameraService::class.java)) }
        stop("remote camera") { context.stopService(Intent(context, RemoteCameraService::class.java)) }
        stop("screen sharing") { context.stopService(Intent(context, ScreenShareService::class.java)) }
        // Tear down WebRTC media before disconnecting its encrypted signaling channel.
        stop("paired-device call") { ShraddhaWebRtcVoiceCallEngine.emergencyStop() }
        stop("carrier phone calls") { ShraddhaInCallService.emergencyStop() }
        stop("call foreground service") { PeerCallForegroundService.stop(context) }
        stop("Home Assistant discovery") { HomeAssistantGateway.emergencyStop() }
        stop("MQTT home control") { MqttHomeAssistantBridge(context).disconnect() }
        stop("social publishing and media uploads") { SocialPublishingClient.emergencyStop() }
        stop("YouTube resumable uploads") { YouTubeVideoPublisher.emergencyStop() }
        stop("device relay") { DeviceLinkManager.disconnect() }
        stop("privacy audit") {
            LocalAuditTrail(context).append(
                "emergency_stop",
                if (failures.isEmpty()) "completed" else "partial",
                "Emergency stop attempted for voice, one-time sensitive field entry, local Operator actions, AI and vision requests, background agents, Website Forge, camera, carrier/paired-device calls, screen-share, Home Assistant discovery, MQTT, social publishing, YouTube uploads and device relay sessions."
            )
        }
        actionStatus = if (failures.isEmpty()) {
            "स्थानीय voice, one-time sensitive field entry, local Operator actions, AI और vision requests, background agents, Website Forge, camera, call, screen-share, Home Assistant discovery, MQTT, social publishing, YouTube uploads और device relay sessions रोकने का अनुरोध पूरा हुआ। Paired device records revoke नहीं हुए; उन्हें Device Center में अलग से revoke करें।"
        } else {
            "Emergency stop चलाया गया, लेकिन कुछ सेवाओं में stop error आया: ${failures.joinToString()}। संबंधित सेवा की स्थिति अलग से जाँचें।"
        }
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NovaTopBar(title = "PRIVACY & SECURITY", navigationIcon = {
            androidx.compose.material3.IconButton(onClick = { navController.popBackStack() }) {
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary
                )
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local-first memory & API keys", color = colors.accent, fontSize = 16.sp)
                Text(
                    "Conversation memory can be stored locally in encrypted app storage. Optional cloud memory sync uses the configured Firebase project and requires its account/rules setup and user consent. By default, the Gemini key is encrypted with an Android Keystore AES-GCM key, and other provider keys use the encrypted feature store. If you configure the password-protected API-key vault, Gemini and provider keys are stored with AES-GCM using a password-derived key (PBKDF2-HMAC-SHA256); the password is not persisted. The vault stays unlocked during the app process until you lock it or the process ends. Forgotten vault passwords cannot be recovered; resetting the vault permanently deletes its stored API keys. API keys, biometric templates and pairing secrets are intentionally excluded from normal backups.",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Voice, camera & screen data", color = colors.accent, fontSize = 16.sp)
                Text(
                    "Voice audio is sent to the provider/backend configured for the active voice mode over its supported secure connection. Visual Lens sends selected camera frames to the configured HTTPS AI backend only while its foreground service is running. Accessibility actions run on-device, but user-requested screen/visual sharing may send encrypted frames to a verified paired device. Android permission indicators and foreground notifications remain visible while capture services run.",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Device pairing & file transfer", color = colors.accent, fontSize = 16.sp)
                Text(
                    "Paired-device visual frames, clipboard text, quick-share attachments and large-file chunks use ECDH-derived AES-GCM encryption after fingerprint verification. The relay enforces category permissions and one-time grants but cannot inspect encrypted attachment contents. Remote actions require target-side approval. File transfers verify chunk indexes, byte lengths and SHA-256 before saving; the current Android transfer limit is 100 MiB. Malware scanning and physical multi-device interruption testing are not yet verified. Disconnecting this phone does not erase the other device's stored files.",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Audit & user control", color = colors.accent, fontSize = 16.sp)
                Text(
                    "The local audit trail stores encrypted event metadata and is designed not to store passwords, API tokens, raw biometrics, screen frames or message bodies. You can stop capture and disconnect the current device's relay session below. To revoke a paired device permanently, use the Device Center's owner-authorized revoke control.",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
                NovaButton(
                    text = "STOP ALL LOCAL LIVE SESSIONS",
                    onClick = { showStopConfirmation = true },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                if (actionStatus.isNotBlank()) Text(actionStatus, color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
    }

    if (showStopConfirmation) {
        AlertDialog(
            onDismissRequest = { showStopConfirmation = false },
            title = { Text("Stop all live sessions?") },
            text = { Text("Voice, active AI requests, background agents, Website Forge, live camera, remote camera, screen sharing, carrier/paired-device calls, Home Assistant discovery, MQTT and this phone's device relay will be stopped. This does not delete paired-device records or revoke the other device.") },
            confirmButton = {
                TextButton(onClick = {
                    stopAllLocalSessions()
                    showStopConfirmation = false
                }) { Text("Stop all") }
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirmation = false }) { Text("Cancel") }
            }
        )
    }
}
