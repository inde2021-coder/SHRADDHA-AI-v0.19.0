package com.Lia.assistant.ui.screens.devices

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Activity
import android.speech.RecognizerIntent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.brain.AndroidIndependentBrainRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import in.shraddha.ai.core.brain.EncryptedRemoteBrainWorkflowMirror
import in.shraddha.ai.core.brain.RemoteBrainWorkflowLink
import in.shraddha.ai.social.SocialPublishingClient

private data class LinkedPeer(
    val id: String,
    val name: String,
    val online: Boolean
)

private data class IncomingTaskHandoff(
    val fromDeviceId: String,
    val taskId: String,
    val title: String,
    val description: String,
    val steps: List<String>
)

private fun extractWhatsAppCloudMessageId(snapshot: JSONObject): String {
    val savedIds = snapshot.optJSONArray("whatsapp_message_ids")
    if (savedIds != null) {
        for (index in savedIds.length() - 1 downTo 0) {
            val candidate = savedIds.optString(index)
            if (candidate.matches(Regex("wamid\\.[A-Za-z0-9._-]{8,200}"))) return candidate
        }
    }
    val results = snapshot.optJSONArray("step_results") ?: return ""
    for (index in results.length() - 1 downTo 0) {
        val evidence = results.optJSONObject(index)?.optString("evidence").orEmpty()
        val candidate = Regex("wamid=([^;\\s]+)").find(evidence)?.groupValues?.getOrNull(1).orEmpty()
        if (candidate.matches(Regex("wamid\\.[A-Za-z0-9._-]{8,200}"))) return candidate
    }
    return ""
}

private fun whatsappCloudStatusLabel(receipt: JSONObject): String {
    val providerStatus = receipt.optString("status", "accepted")
    val errorCode = receipt.optString("errorCode")
    return when (providerStatus) {
        "read" -> "WhatsApp: Read"
        "delivered" -> "WhatsApp: Delivered"
        "sent" -> "WhatsApp: Sent; handset delivery not yet confirmed"
        "failed" -> "WhatsApp: Failed" + if (errorCode.isNotBlank()) " • code $errorCode" else ""
        else -> "WhatsApp: Waiting for Meta webhook receipt"
    }
}

private fun isRecoverableWorkflowListCommand(raw: String): Boolean {
    val value = raw.trim().lowercase()
    if (value.isBlank()) return false
    return listOf(
        "recoverable workflow", "workflow recovery list", "list recoverable",
        "show recoverable workflows", "workflow list", "resume workflow list",
        "रुके हुए workflow", "रुके हुए वर्कफ़्लो", "अधूरे workflow",
        "अधूरे वर्कफ़्लो", "रिकवरी वर्कफ़्लो", "workflow की सूची"
    ).any(value::contains)
}

@Composable
fun DeviceCenterScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val assistantName = NovaPreferences.getString(
        context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
    ).trim().ifBlank { AssistantBrand.FULL_NAME }

    var baseUrl by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf("$assistantName Android") }
    var pairingCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("इस फोन का कोई live relay status अभी उपलब्ध नहीं है।") }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var peers by remember { mutableStateOf(emptyList<LinkedPeer>()) }
    var selectedPeerId by remember { mutableStateOf("") }
    var pendingFingerprint by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showClearPairing by remember { mutableStateOf(false) }
    var commandText by remember { mutableStateOf("") }
    var translationInput by remember { mutableStateOf("") }
    var translationOutput by remember { mutableStateOf("") }
    var translationSource by remember { mutableStateOf("hi") }
    var translationTarget by remember { mutableStateOf("mr") }
    var translationBusy by remember { mutableStateOf(false) }
    var taskTitle by remember { mutableStateOf("") }
    var taskDescription by remember { mutableStateOf("") }
    var taskSteps by remember { mutableStateOf("") }
    var brainHandoffBusy by remember { mutableStateOf(false) }
    var activeBrainWorkflowId by remember { mutableStateOf("") }
    var activeBrainWorkflowPeerId by remember { mutableStateOf("") }
    var workflowProgress by remember { mutableStateOf("अभी कोई Windows workflow snapshot उपलब्ध नहीं है।") }
    var workflowStatus by remember { mutableStateOf("") }
    var workflowLastResult by remember { mutableStateOf("") }
    var workflowWhatsAppMessageId by remember { mutableStateOf("") }
    var whatsappDeliveryStatus by remember { mutableStateOf("") }
    var whatsappStatusBusy by remember { mutableStateOf(false) }
    var whatsappStatusRefreshVersion by remember { mutableStateOf(0) }
    var workflowPendingApprovalIds by remember { mutableStateOf(emptyList<String>()) }
    var workflowReviewStepIds by remember { mutableStateOf(emptyList<String>()) }
    var workflowNotExecutedStepIds by remember { mutableStateOf(emptyList<String>()) }
    var recoverableWorkflows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var recoverableWorkflowPeerId by remember { mutableStateOf("") }
    var workflowResumePreview by remember { mutableStateOf("") }
    var workflowResumePreviewSafe by remember { mutableStateOf(false) }
    var incomingTask by remember { mutableStateOf<IncomingTaskHandoff?>(null) }

    LaunchedEffect(context) {
        val savedLink = withContext(Dispatchers.IO) {
            EncryptedRemoteBrainWorkflowMirror(context.applicationContext).load().getOrNull()
        }
        if (savedLink != null) {
            activeBrainWorkflowId = savedLink.workflowId
            activeBrainWorkflowPeerId = savedLink.peerId
            workflowStatus = savedLink.status
            runCatching { JSONObject(savedLink.snapshotJson) }.getOrNull()?.let { snapshot ->
                workflowPendingApprovalIds = snapshot.optJSONArray("pending_approval")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
                } ?: emptyList()
                workflowReviewStepIds = snapshot.optJSONArray("review_steps")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
                } ?: emptyList()
                workflowNotExecutedStepIds = snapshot.optJSONArray("not_executed_steps")?.let { array ->
                    (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                } ?: emptyList()
                val ready = snapshot.optJSONObject("ready_step")?.optString("id").orEmpty()
                val preview = snapshot.optJSONObject("resume_preview")
                workflowResumePreviewSafe = preview?.optBoolean("safe_to_resume", false) == true
                workflowResumePreview = preview?.optString("message").orEmpty() +
                    (preview?.optString("next_step")?.takeIf(String::isNotBlank)?.let { " • अगला automatic step: $it" } ?: "")
                workflowWhatsAppMessageId = extractWhatsAppCloudMessageId(snapshot)
                val results = snapshot.optJSONArray("step_results")
                val last = results?.optJSONObject((results.length() - 1).coerceAtLeast(0))
                workflowLastResult = last?.let {
                    (it.optString("status") + " • " + it.optString("summary") + " • " + it.optString("evidence")).take(700)
                }.orEmpty()
                workflowProgress = "Windows: $workflowStatus • ready step: ${ready.ifBlank { "none" }} • pending approvals: ${workflowPendingApprovalIds.size} • recovery steps: ${workflowReviewStepIds.size} • confirmed not-run: ${workflowNotExecutedStepIds.size} • restored"
            }
        }
    }

    DisposableEffect(context) {
        DeviceLinkManager.initialize(context)
        DeviceLinkManager.onStatus = { message ->
            mainHandler.post {
                status = message
                if (message.contains("Secure relay connected", ignoreCase = true) ||
                    message.startsWith("Connected •")) connected = true
                if (message.startsWith("Disconnected") ||
                    message.startsWith("Relay error") ||
                    message.contains("User disconnected", ignoreCase = true)) connected = false
            }
        }
        DeviceLinkManager.onPeerMessage = { message ->
            mainHandler.post {
                when (message.optString("type")) {
                    "connected" -> {
                        val devices = message.optJSONArray("devices")
                        val localId = DeviceLinkManager.deviceId.orEmpty()
                        peers = (0 until (devices?.length() ?: 0)).mapNotNull { index ->
                            val item = devices?.optJSONObject(index) ?: return@mapNotNull null
                            val id = item.optString("id")
                            if (id.isBlank() || id == localId) null else LinkedPeer(
                                id = id,
                                name = item.optString("name", "Paired device"),
                                online = item.optBoolean("online")
                            )
                        }
                        if (selectedPeerId !in peers.map { it.id }) selectedPeerId = peers.firstOrNull()?.id.orEmpty()
                    }
                    "device_revoked" -> {
                        val revoked = message.optString("deviceId")
                        peers = peers.filterNot { it.id == revoked }
                        if (selectedPeerId == revoked) selectedPeerId = peers.firstOrNull()?.id.orEmpty()
                    }
                    "peer_status" -> status = message.optString("name", "Device") + ": " +
                        if (message.optBoolean("online")) "online" else "offline"
                    "translation_response" -> {
                        translationBusy = false
                        if (message.optBoolean("ok")) {
                            translationOutput = message.optString("translation").take(20000)
                            status = "Windows PC से offline translation प्राप्त हुआ।"
                        } else status = "Offline translation नहीं हुआ: " + message.optString("error").take(400)
                    }
                    "task_handoff" -> {
                        val task = message.optJSONObject("task")
                        val taskId = task?.optString("id").orEmpty()
                        val expiresAt = message.optLong("expiresAt", 0L)
                        val now = System.currentTimeMillis()
                        if (task != null && message.optString("fromDeviceId").isNotBlank() &&
                            taskId.matches(Regex("[A-Za-z0-9_-]{12,64}")) &&
                            expiresAt in (now + 1)..(now + 15 * 60_000L) &&
                            task.optString("title").isNotBlank() && task.optString("description").isNotBlank()) {
                            val rawSteps = task.optJSONArray("steps")
                            val steps = (0 until (rawSteps?.length() ?: 0)).take(12)
                                .mapNotNull { rawSteps?.optString(it)?.takeIf(String::isNotBlank)?.take(300) }
                            incomingTask = IncomingTaskHandoff(
                                fromDeviceId = message.optString("fromDeviceId"),
                                taskId = taskId,
                                title = task.optString("title").take(120),
                                description = task.optString("description").take(3_000),
                                steps = steps
                            )
                            status = "नया encrypted task handoff आया है। स्वीकार करने से पहले विवरण जाँचें।"
                        } else {
                            status = "Expired or malformed task handoff blocked."
                        }
                    }
                    "task_handoff_response" -> {
                        activeBrainWorkflowId = message.optString("workflowId").take(80)
                        activeBrainWorkflowPeerId = message.optString("fromDeviceId").take(80)
                        message.optJSONObject("workflowSnapshot")?.takeIf { it.has("request_id") }?.let { snapshot ->
                            workflowStatus = snapshot.optString("status")
                            val ready = snapshot.optJSONObject("ready_step")?.optString("id").orEmpty()
                            workflowPendingApprovalIds = snapshot.optJSONArray("pending_approval")?.let { array ->
                                (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                            } ?: emptyList()
                            workflowReviewStepIds = snapshot.optJSONArray("review_steps")?.let { array ->
                                (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                            } ?: emptyList()
                workflowNotExecutedStepIds = snapshot.optJSONArray("not_executed_steps")?.let { array ->
                    (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                } ?: emptyList()
                            workflowWhatsAppMessageId = extractWhatsAppCloudMessageId(snapshot)
                            whatsappStatusRefreshVersion += 1
                            val results = snapshot.optJSONArray("step_results")
                            val last = results?.optJSONObject((results.length() - 1).coerceAtLeast(0))
                            workflowLastResult = last?.let {
                                (it.optString("status") + " • " + it.optString("summary") + " • " + it.optString("evidence")).take(700)
                            }.orEmpty()
                            workflowProgress = "Windows: $workflowStatus • ready step: ${ready.ifBlank { "none" }} • pending approvals: ${workflowPendingApprovalIds.size} • recovery steps: ${workflowReviewStepIds.size} • confirmed not-run: ${workflowNotExecutedStepIds.size}"
                            val workflowId = activeBrainWorkflowId
                            val workflowPeerId = activeBrainWorkflowPeerId
                            scope.launch(Dispatchers.IO) {
                                EncryptedRemoteBrainWorkflowMirror(context.applicationContext).save(
                                    RemoteBrainWorkflowLink(workflowId, workflowPeerId, workflowStatus, snapshot.toString(), System.currentTimeMillis())
                                )
                            }
                        }
                        status = if (message.optBoolean("accepted")) {
                            "Paired device ने task handoff स्वीकार किया: " + message.optString("note").take(300) +
                                " • workflow: " + message.optString("workflowStatus", "reviewed")
                        } else {
                            "Paired device ने task handoff अस्वीकार किया: " + message.optString("note").take(300)
                        }
                    }
                    "brain_workflow_control_response" -> {
                        val action = message.optString("action")
                        val responseWorkflowId = message.optString("workflowId")
                        val responsePeerId = message.optString("fromDeviceId").take(80)
                        val result = message.optJSONObject("result")
                        if (action == "LIST_RECOVERABLE" && result != null) {
                            val items = result.optJSONArray("workflows")
                            recoverableWorkflowPeerId = responsePeerId
                            recoverableWorkflows = (0 until (items?.length() ?: 0)).mapNotNull { index ->
                                items?.optJSONObject(index)?.takeIf {
                                    it.optString("request_id").matches(Regex("[A-Za-z0-9_-]{1,80}"))
                                }
                            }
                            status = if (recoverableWorkflows.isEmpty()) {
                                "Windows पर कोई paused या interrupted workflow नहीं मिला।"
                            } else {
                                "Windows की ${recoverableWorkflows.size} recoverable workflow मिलीं। किसी एक का resume-preview चुनें।"
                            }
                        } else {
                            if (action == "RESUME_PREVIEW" && responseWorkflowId.isNotBlank()) {
                                activeBrainWorkflowId = responseWorkflowId.take(80)
                                activeBrainWorkflowPeerId = responsePeerId
                            } else if (activeBrainWorkflowId.isBlank() && responseWorkflowId.isNotBlank()) {
                                activeBrainWorkflowId = responseWorkflowId.take(80)
                                activeBrainWorkflowPeerId = responsePeerId
                            }
                            result?.takeIf {
                                it.has("request_id") && (responseWorkflowId.isBlank() || responseWorkflowId == activeBrainWorkflowId)
                            }?.let { snapshot ->
                                workflowStatus = snapshot.optString("status", message.optString("status"))
                                val ready = snapshot.optJSONObject("ready_step")?.optString("id").orEmpty()
                                workflowPendingApprovalIds = snapshot.optJSONArray("pending_approval")?.let { array ->
                                    (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                                } ?: emptyList()
                                workflowReviewStepIds = snapshot.optJSONArray("review_steps")?.let { array ->
                                    (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                                } ?: emptyList()
                                workflowNotExecutedStepIds = snapshot.optJSONArray("not_executed_steps")?.let { array ->
                                    (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf(String::isNotBlank) }
                                } ?: emptyList()
                                workflowWhatsAppMessageId = extractWhatsAppCloudMessageId(snapshot)
                                whatsappStatusRefreshVersion += 1
                                val results = snapshot.optJSONArray("step_results")
                                val last = results?.optJSONObject((results.length() - 1).coerceAtLeast(0))
                                workflowLastResult = last?.let {
                                    (it.optString("status") + " • " + it.optString("summary") + " • " + it.optString("evidence")).take(700)
                                }.orEmpty()
                                if (action == "RESUME_PREVIEW") {
                                    val preview = snapshot.optJSONObject("resume_preview")
                                    workflowResumePreviewSafe = preview?.optBoolean("safe_to_resume", false) == true
                                    workflowResumePreview = preview?.optString("message").orEmpty() +
                                        (preview?.optString("next_step")?.takeIf(String::isNotBlank)?.let { " • अगला automatic step: $it" } ?: "")
                                } else {
                                    workflowResumePreviewSafe = false
                                    workflowResumePreview = ""
                                }
                                workflowProgress = "Windows: $workflowStatus • ready step: ${ready.ifBlank { "none" }} • pending approvals: ${workflowPendingApprovalIds.size} • recovery steps: ${workflowReviewStepIds.size} • confirmed not-run: ${workflowNotExecutedStepIds.size}"
                                val workflowId = activeBrainWorkflowId
                                val workflowPeerId = responsePeerId.ifBlank { activeBrainWorkflowPeerId }
                                activeBrainWorkflowPeerId = workflowPeerId
                                scope.launch(Dispatchers.IO) {
                                    EncryptedRemoteBrainWorkflowMirror(context.applicationContext).save(
                                        RemoteBrainWorkflowLink(workflowId, workflowPeerId, workflowStatus, snapshot.toString(), System.currentTimeMillis())
                                    )
                                }
                            }
                            status = "Windows workflow " + action + ": " +
                                message.optString("status") + " • " + message.optString("message", "").take(300)
                        }
                    }
                    "remote_action_result" -> {
                        val companionEvidenceReceived = message.optJSONObject("evidence") != null
                        val outcome = message.optString("outcome").take(80)
                        val retry = message.optBoolean("automatic_retry", false)
                        val state = when {
                            companionEvidenceReceived && outcome == "REVIEW_REQUIRED" ->
                                "Companion evidence received • REVIEW REQUIRED • not independently verified"
                            companionEvidenceReceived ->
                                "Companion evidence received • not independently verified"
                            message.optBoolean("ok") -> "Action result accepted"
                            outcome == "UNCERTAIN_TIMEOUT" -> "Outcome unknown • inspect target app • do not resend"
                            else -> "Failed / unverified; do not assume completion"
                        }
                        status = "$state • outcome: $outcome • automatic retry: $retry • " +
                            message.optString("result").take(4000)
                    }
                    "control_mode" -> {
                        val granted = message.optBoolean("enabled",
                            message.optBoolean("approved", message.optBoolean("allowed", false)))
                        val minutes = message.optInt("minutes", 5).coerceIn(1, 5)
                        status = if (granted) {
                            "Windows PC ने $minutes मिनट के लिए remote control अनुमति दी है। हर AKKPS action पर अलग approval आएगा।"
                        } else {
                            "Windows PC ने remote control अनुमति नहीं दी। कोई command execute नहीं होगी।"
                        }
                    }
                    else -> status = message.optString("type", "Relay message received")
                }
            }
        }
        DeviceLinkManager.onE2EVerification = { peerId, fingerprint ->
            mainHandler.post { pendingFingerprint = peerId to fingerprint }
        }
        onDispose {
            DeviceLinkManager.onStatus = null
            DeviceLinkManager.onPeerMessage = null
            DeviceLinkManager.onE2EVerification = null
        }
    }

    LaunchedEffect(Unit) {
        DeviceLinkManager.restore(context) { result ->
            mainHandler.post {
                result.onSuccess { pair ->
                    connected = true
                    pairingCode = pair.code
                    status = "Saved pairing restored. Waiting for the paired PC/device list."
                }.onFailure { error ->
                    status = error.message ?: "No saved pairing. Create a session or join with a pairing code."
                }
            }
        }
    }

    LaunchedEffect(workflowWhatsAppMessageId, whatsappStatusRefreshVersion) {
        val messageId = workflowWhatsAppMessageId.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        whatsappDeliveryStatus = "WhatsApp: Checking Meta delivery receipt…"
        whatsappStatusBusy = true
        try {
            repeat(6) { attempt ->
                val lookup = withContext(Dispatchers.IO) {
                    runCatching { SocialPublishingClient.whatsappCloudStatus(context.applicationContext, messageId) }
                }
                if (lookup.isFailure) {
                    if (workflowWhatsAppMessageId == messageId) {
                        whatsappDeliveryStatus = lookup.exceptionOrNull()?.localizedMessage ?: "WhatsApp status lookup failed."
                    }
                    return@LaunchedEffect
                }
                if (workflowWhatsAppMessageId != messageId) return@LaunchedEffect
                val receipt = lookup.getOrThrow()
                val providerStatus = receipt.optString("status", "accepted")
                whatsappDeliveryStatus = whatsappCloudStatusLabel(receipt)
                if (providerStatus in setOf("delivered", "read", "failed")) return@LaunchedEffect
                if (attempt < 5) delay(10_000L)
            }
        } finally {
            whatsappStatusBusy = false
        }
    }

    val speechIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Shraddha AI को PC command बोलें")
        }
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            commandText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (commandText.isBlank()) status = "आवाज़ समझ नहीं आई। फिर से बोलें या लिखें।"
        }
    }
    val selectedPeer = peers.firstOrNull { it.id == selectedPeerId }
    val peerTrusted = selectedPeerId.isNotBlank() && DeviceLinkManager.isE2ETrusted(selectedPeerId)

    Column(
        modifier = Modifier.fillMaxSize().nightSky()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = "PC CONTROL CENTER",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Devices, contentDescription = null, tint = colors.accent)
                Column(Modifier.padding(start = 10.dp)) {
                    Text("$assistantName • PC Control", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Secure remote access • Internet से भी काम करेगा", color = colors.textSecondary, fontSize = 11.sp)
                }
            }
            Text(status, color = if (connected) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 12.sp)
            Text(
                "पहले PC pair करें। PC पर Remote Control ON और हर action की local approval जरूरी है।",
                color = colors.textSecondary, fontSize = 11.sp
            )
        }

        NovaGlassCard {
            Text("PAIR OR JOIN A DEVICE", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            NovaTextField(value = baseUrl, onValueChange = { baseUrl = it.trim() }, modifier = Modifier.fillMaxWidth(), placeholder = "https://your-secure-relay.example.com")
            NovaTextField(value = deviceName, onValueChange = { deviceName = it.take(80) }, modifier = Modifier.fillMaxWidth(), placeholder = "This device name")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaButton(
                    text = if (busy) "Connecting…" else "Create Session",
                    onClick = {
                        if (!baseUrl.trim().startsWith("https://")) {
                            status = "केवल HTTPS relay URL स्वीकार किया जाता है।"
                        } else if (deviceName.isBlank()) {
                            status = "इस device का नाम लिखें।"
                        } else {
                            busy = true
                            DeviceLinkManager.createSession(context, baseUrl.trim(), deviceName.trim()) { result ->
                                mainHandler.post {
                                    result.onSuccess { pair ->
                                        pairingCode = pair.code
                                        connected = true
                                        status = "Session created. Pair your Windows companion with the code below."
                                    }.onFailure { status = it.message ?: "Could not create a secure session." }
                                    busy = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    type = NovaButtonType.PRIMARY
                )
                NovaButton(
                    text = "Restore",
                    onClick = {
                        busy = true
                        DeviceLinkManager.restore(context) { result ->
                            mainHandler.post {
                                result.onSuccess { pairingCode = it.code; connected = true; status = "Saved device pairing restored." }
                                    .onFailure { status = it.message ?: "No saved pairing is available." }
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    type = NovaButtonType.SECONDARY
                )
            }
            if (pairingCode.isNotBlank()) {
                Text("PAIRING CODE", color = colors.textTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(pairingCode, color = colors.accent, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                NovaButton(
                    text = "Copy Pairing Code",
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Device pairing code", pairingCode))
                        status = "Pairing code copied. Share it only with the device you intend to pair."
                    },
                    type = NovaButtonType.SECONDARY
                )
            }
            NovaTextField(value = joinCode, onValueChange = { joinCode = it.filter(Char::isLetterOrDigit).take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = "Enter pairing code to join")
            NovaButton(
                text = "Join Existing Session",
                onClick = {
                    if (!baseUrl.trim().startsWith("https://") || joinCode.isBlank() || deviceName.isBlank()) {
                        status = "HTTPS relay URL, device name and pairing code are required."
                    } else {
                        busy = true
                        DeviceLinkManager.joinSession(context, baseUrl.trim(), deviceName.trim(), joinCode.trim()) { result ->
                            mainHandler.post {
                                result.onSuccess { connected = true; status = "Joined session. Waiting for peer fingerprint verification." }
                                    .onFailure { status = it.message ?: "Could not join the session." }
                                busy = false
                            }
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY
            )
        }

        NovaGlassCard {
            Text("PAIRED DEVICES", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            if (peers.isEmpty()) {
                Text("No paired peer has been reported by the relay yet. Keep the companion open and refresh/reconnect.", color = colors.textSecondary, fontSize = 12.sp)
            } else {
                peers.forEach { peer ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(peer.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(peer.id, color = colors.textTertiary, fontSize = 9.sp)
                            Text(if (peer.online) "ONLINE" else "OFFLINE", color = if (peer.online) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 9.sp)
                        }
                        NovaButton(
                            text = if (selectedPeerId == peer.id) "Selected" else "Select",
                            onClick = {
                                if (selectedPeerId != peer.id) {
                                    recoverableWorkflows = emptyList()
                                    recoverableWorkflowPeerId = ""
                                }
                                selectedPeerId = peer.id
                            },
                            type = if (selectedPeerId == peer.id) NovaButtonType.PRIMARY else NovaButtonType.SECONDARY
                        )
                    }
                }
            }
        }

        selectedPeer?.let { peer ->
            NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
                Text("CONNECTED DEVICE", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(peer.name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (peerTrusted) "Secure link verified" else "पहले दोनों devices पर एक जैसा security fingerprint verify करें।",
                    color = if (peerTrusted) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 11.sp
                )
                NovaButton(
                    text = "Request PC Control",
                    onClick = {
                        status = if (DeviceLinkManager.requestRemoteControl(peer.id, 5)) {
                            "Windows PC पर “Allow paired-device PC + AKKPS actions” चालू करके request approve करें। उसके बाद हर command पर अलग approval आएगा।"
                        } else "Request नहीं भेजा गया। Connection जाँचें।"
                    },
                    enabled = connected && peer.online && peerTrusted,
                    modifier = Modifier.fillMaxWidth()
                )
                NovaTextField(
                    value = commandText,
                    onValueChange = { commandText = it.take(8500) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "जैसे: Open Notepad, akkps map inspect, akkps awd add Drying events button Add row"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NovaButton(
                        text = "🎙 बोलें",
                        onClick = { speechLauncher.launch(speechIntent) },
                        modifier = Modifier.weight(1f),
                        type = NovaButtonType.SECONDARY,
                        enabled = connected && peer.online && peerTrusted
                    )
                    NovaButton(
                        text = if (busy) "Sending…" else "Send command",
                        onClick = {
                            if (isRecoverableWorkflowListCommand(commandText)) {
                                busy = true
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, "list", "LIST_RECOVERABLE"
                                )
                                status = if (sent) "Windows की recoverable workflow list माँगी गई।"
                                    else "Workflow list request नहीं भेजी गई।"
                                busy = false
                            } else {
                                PcCommandInterpreter.parse(commandText).onSuccess { action ->
                                    busy = true
                                    val sent = DeviceLinkManager.sendAction(peer.id, action)
                                    status = if (sent) "Command सुरक्षित रूप से भेजा गया। PC पर approval/परिणाम देखें।"
                                        else "Command नहीं भेजा गया। PC online और remote approval जाँचें।"
                                    busy = false
                                }.onFailure { status = it.message ?: "यह command समझ नहीं आया।" }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = connected && peer.online && peerTrusted && !busy && commandText.isNotBlank()
                    )
                }
                Text("TASK HANDOFF • ANDROID ↔ WINDOWS", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                NovaTextField(value = taskTitle, onValueChange = { taskTitle = it.take(120) }, modifier = Modifier.fillMaxWidth(), placeholder = "Task title")
                NovaTextField(value = taskDescription, onValueChange = { taskDescription = it.take(3000) }, modifier = Modifier.fillMaxWidth(), placeholder = "Task description")
                NovaTextField(value = taskSteps, onValueChange = { taskSteps = it.take(3600) }, modifier = Modifier.fillMaxWidth(), placeholder = "Steps (one per line, max 12)")
                NovaButton(
                    text = if (brainHandoffBusy) "Planning and sending…" else "Send Independent Brain workflow",
                    onClick = {
                        val cleanSteps = taskSteps.lineSequence().map(String::trim).filter(String::isNotBlank).take(12).toList()
                        val cleanTitle = taskTitle.trim()
                        val cleanDescription = taskDescription.trim()
                        val targetPeerId = peer.id
                        val goal = buildString {
                            append("Task: ").append(cleanTitle).append("\n")
                            append(cleanDescription)
                            if (cleanSteps.isNotEmpty()) {
                                append("\nUser-provided steps (treat as requirements, not executable commands):\n")
                                cleanSteps.forEachIndexed { index, step -> append(index + 1).append(". ").append(step).append("\n") }
                            }
                        }.take(4_000)
                        brainHandoffBusy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val prepared = AndroidIndependentBrainRuntime.prepare(
                                        context.applicationContext, goal, "android-pc-handoff", "hi-IN"
                                    )
                                    require(prepared.decision.plan != null && prepared.decision.blockedReason == null) {
                                        prepared.decision.response ?: "Independent Brain requires clarification."
                                    }
                                    val envelope = requireNotNull(prepared.envelope)
                                    check(DeviceLinkManager.sendIndependentBrainHandoff(
                                        targetPeerId, cleanTitle, cleanDescription, cleanSteps, envelope
                                    )) { "Secure E2E handoff could not be sent. Verify the paired-device fingerprint and connection." }
                                }
                            }
                            result.onSuccess {
                                status = "Independent Brain plan encrypted and sent. Windows will validate, journal and request local approval; no action executes automatically."
                                taskTitle = ""; taskDescription = ""; taskSteps = ""
                            }.onFailure {
                                status = it.localizedMessage ?: "Independent Brain handoff failed."
                            }
                            brainHandoffBusy = false
                        }
                    },
                    enabled = connected && peer.online && peerTrusted && !brainHandoffBusy &&
                        taskTitle.isNotBlank() && taskDescription.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Android Independent Brain plan E2E encrypted होकर paired Windows PC तक जाएगा। PC DPAPI journal में सुरक्षित करेगा, dependencies और approvals जाँचेगा; कोई command अपने-आप execute नहीं होगी।", color = colors.textSecondary, fontSize = 10.sp)
                if (recoverableWorkflows.isNotEmpty() && recoverableWorkflowPeerId == peer.id) {
                    Text("RECOVERABLE WINDOWS WORKFLOWS", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    recoverableWorkflows.forEach { item ->
                        val workflowId = item.optString("request_id")
                        Text(
                            item.optString("goal").ifBlank { "Windows workflow" } +
                                " • " + item.optString("status") + " • " + workflowId.take(16),
                            color = colors.textSecondary, fontSize = 10.sp
                        )
                        NovaButton(
                            text = "Preview safe resume",
                            onClick = {
                                activeBrainWorkflowId = workflowId
                                activeBrainWorkflowPeerId = peer.id
                                workflowResumePreview = "Windows से read-only resume preview माँगा जा रहा है…"
                                workflowResumePreviewSafe = false
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, workflowId, "RESUME_PREVIEW"
                                )
                                status = if (sent) "Read-only resume preview माँगा गया। कोई step execute नहीं होगा।"
                                    else "Resume preview request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.fillMaxWidth(),
                            type = NovaButtonType.SECONDARY
                        )
                    }
                }
                if (activeBrainWorkflowId.isNotBlank() && activeBrainWorkflowPeerId == peer.id) {
                    Text("WINDOWS WORKFLOW • " + activeBrainWorkflowId.take(16), color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(workflowProgress, color = colors.textSecondary, fontSize = 10.sp)
                    if (workflowResumePreview.isNotBlank()) {
                        Text(
                            "RESUME PREVIEW • " + workflowResumePreview +
                                if (workflowResumePreviewSafe) " • Safe after explicit local confirmation" else " • Resume blocked until review is complete",
                            color = if (workflowResumePreviewSafe) Color(0xFF58D6A5) else colors.textSecondary,
                            fontSize = 10.sp
                        )
                    }
                    if (workflowLastResult.isNotBlank()) {
                        Text("Latest Windows result: $workflowLastResult", color = colors.textSecondary, fontSize = 10.sp)
                    }
                    if (workflowWhatsAppMessageId.isNotBlank()) {
                        NovaButton(
                            text = if (whatsappStatusBusy) "Checking WhatsApp delivery…" else "Check WhatsApp delivery",
                            onClick = {
                                whatsappStatusBusy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            SocialPublishingClient.whatsappCloudStatus(
                                                context.applicationContext, workflowWhatsAppMessageId
                                            )
                                        }
                                    }
                                    result.onSuccess { receipt ->
                                        whatsappDeliveryStatus = whatsappCloudStatusLabel(receipt)
                                        status = whatsappDeliveryStatus
                                    }.onFailure {
                                        whatsappDeliveryStatus = it.localizedMessage ?: "WhatsApp status lookup failed."
                                        status = whatsappDeliveryStatus
                                    }
                                    whatsappStatusBusy = false
                                }
                            },
                            enabled = !whatsappStatusBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (whatsappDeliveryStatus.isNotBlank()) {
                            Text(whatsappDeliveryStatus, color = colors.textSecondary, fontSize = 10.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        NovaButton(
                            text = "Inspect",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(peer.id, activeBrainWorkflowId, "INSPECT")
                                status = if (sent) "Windows workflow का ताज़ा status माँगा गया।" else "Inspect request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.weight(1f)
                        )
                        NovaButton(
                            text = "Approve",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, activeBrainWorkflowId, "APPROVE", workflowPendingApprovalIds
                                )
                                status = if (sent) "Windows पर exact pending steps की approval भेजी गई।" else "Approval request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted && workflowPendingApprovalIds.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        )
                        NovaButton(
                            text = "Pause",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(peer.id, activeBrainWorkflowId, "PAUSE")
                                status = if (sent) "Windows से pause confirmation माँगी गई।" else "Workflow control request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.weight(1f)
                        )
                        NovaButton(
                            text = "Resume",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(peer.id, activeBrainWorkflowId, "RESUME")
                                status = if (sent) "Windows से resume confirmation माँगी गई।" else "Workflow control request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.weight(1f)
                        )
                        NovaButton(
                            text = "Stop",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(peer.id, activeBrainWorkflowId, "STOP")
                                status = if (sent) "Windows से stop confirmation माँगी गई।" else "Workflow control request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (workflowStatus in setOf("NEEDS_REVIEW", "PAUSED")) {
                        NovaButton(
                            text = "Preview safe resume",
                            onClick = {
                                workflowResumePreview = "Windows से read-only resume preview माँगा जा रहा है…"
                                workflowResumePreviewSafe = false
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, activeBrainWorkflowId, "RESUME_PREVIEW"
                                )
                                status = if (sent) "Read-only resume preview माँगा गया। कोई step execute नहीं होगा।"
                                    else "Resume preview request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.fillMaxWidth(),
                            type = NovaButtonType.SECONDARY
                        )
                    }
                    if (workflowReviewStepIds.isNotEmpty()) {
                        NovaButton(
                            text = "Reconcile interrupted step",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, activeBrainWorkflowId, "RECONCILE", listOf(workflowReviewStepIds.first())
                                )
                                status = if (sent) "Windows पर local evidence-based recovery अनुरोध भेजा गया।" else "Recovery request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (workflowStatus == "PAUSED" && workflowResumePreviewSafe) {
                        NovaButton(
                            text = "Resume paused workflow",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, activeBrainWorkflowId, "RESUME"
                                )
                                status = if (sent) "Windows पर paused workflow resume अनुरोध भेजा गया। Local confirmation आवश्यक है।"
                                    else "Resume request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (workflowStatus == "NEEDS_REVIEW" && workflowReviewStepIds.isEmpty() && workflowResumePreviewSafe) {
                        NovaButton(
                            text = "Continue after review",
                            onClick = {
                                val sent = DeviceLinkManager.sendIndependentBrainControl(
                                    peer.id, activeBrainWorkflowId, "RESUME_AFTER_REVIEW"
                                )
                                status = if (sent) "Windows पर reviewed workflow resume अनुरोध भेजा गया।" else "Resume request नहीं भेजी गई।"
                            },
                            enabled = connected && peer.online && peerTrusted,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Text("OFFLINE TRANSLATION • WINDOWS PC", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                NovaTextField(value = translationInput, onValueChange = { translationInput = it.take(5000) }, modifier = Modifier.fillMaxWidth(), placeholder = "अनुवाद के लिए text लिखें (अधिकतम 5000 अक्षर)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaTextField(value = translationSource, onValueChange = { translationSource = it.trim().lowercase().take(2) }, modifier = Modifier.weight(1f), placeholder = "Source: hi")
                    NovaTextField(value = translationTarget, onValueChange = { translationTarget = it.trim().lowercase().take(2) }, modifier = Modifier.weight(1f), placeholder = "Target: mr")
                }
                NovaButton(text = if (translationBusy) "Translating…" else "Translate on paired PC", onClick = {
                    val requestId = DeviceLinkManager.requestPcTranslation(peer.id, translationInput, translationSource, translationTarget)
                    translationBusy = requestId != null
                    status = if (requestId != null) "Translation request securely sent. Windows PC approval is required."
                        else "Request नहीं भेजा गया। Language codes hi/en/mr/sa, connection और text जाँचें।"
                }, enabled = connected && peer.online && peerTrusted && !translationBusy && translationInput.isNotBlank() && translationSource != translationTarget, modifier = Modifier.fillMaxWidth())
                if (translationOutput.isNotBlank()) {
                    NovaTextField(value = translationOutput, onValueChange = {}, modifier = Modifier.fillMaxWidth(), placeholder = "Translation result")
                    NovaButton(text = "Copy translation", onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Shraddha translation", translationOutput))
                        status = "Translation copied."
                    }, type = NovaButtonType.SECONDARY)
                }
                Text(
                    "बोलकर या लिखकर PC चलाएँ। AKKPS voice उदाहरण: “akkps map inspect”, “akkps awd add Drying events button Add row”, “akkps autocomplete Village search Jabalpur choose Jabalpur”, “akkps map draw Draw polygon”. Text में autocomplete के लिए “akkps autocomplete Village | Jabalpur | Jabalpur” और boundary reopen के लिए “akkps boundary reopen BOUNDARY-ID” लिखें। AWD fill JSON text command से दें। हर action पर Windows PC की अलग अनुमति जरूरी है।",
                    color = colors.textSecondary, fontSize = 10.sp
                )
            }
        }

        NovaGlassCard {
            Text("SESSION SECURITY", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            NovaButton(
                text = "Disconnect (keep saved pairing)",
                onClick = {
                    DeviceLinkManager.disconnect(context, clearSavedCredentials = false)
                    connected = false
                    peers = emptyList()
                    status = "Disconnected. Encrypted pairing remains saved on this phone."
                },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY
            )
            NovaButton(
                text = "Clear This Phone’s Saved Pairing",
                onClick = { showClearPairing = true },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.TEXT
            )
        }
    }

    incomingTask?.let { task ->
        AlertDialog(
            onDismissRequest = { incomingTask = null },
            title = { Text("Review incoming task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.title, fontWeight = FontWeight.Bold)
                    Text(task.description)
                    if (task.steps.isNotEmpty()) {
                        Text("Steps", fontWeight = FontWeight.SemiBold)
                        task.steps.forEachIndexed { index, step -> Text((index + 1).toString() + ". " + step) }
                    }
                    Text("यह केवल task handoff है। Accept करने से कोई action अपने-आप execute नहीं होगा।")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sent = DeviceLinkManager.respondTaskHandoff(task.fromDeviceId, task.taskId, true, "Reviewed and accepted")
                    status = if (sent) "Task handoff accepted; no automatic execution was started."
                        else "Task acceptance response नहीं भेजा जा सका।"
                    incomingTask = null
                }) { Text("Accept") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val sent = DeviceLinkManager.respondTaskHandoff(task.fromDeviceId, task.taskId, false, "Declined by user")
                    status = if (sent) "Task handoff declined." else "Task decline response नहीं भेजा जा सका।"
                    incomingTask = null
                }) { Text("Decline") }
            }
        )
    }

    pendingFingerprint?.let { (peerId, fingerprint) ->
        AlertDialog(
            onDismissRequest = { pendingFingerprint = null },
            title = { Text("Verify paired device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Peer ID: $peerId")
                    Text("Fingerprint:", fontWeight = FontWeight.Bold)
                    Text(fingerprint, color = colors.accent)
                    Text("Compare this fingerprint with the paired device using a trusted channel. Only confirm if both devices display the same value.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val confirmed = DeviceLinkManager.confirmE2EPeer(peerId, fingerprint)
                    status = if (confirmed) "Local fingerprint confirmed. Waiting for peer confirmation." else "Fingerprint confirmation failed."
                    pendingFingerprint = null
                }) { Text("Confirm fingerprint") }
            },
            dismissButton = {
                TextButton(onClick = { pendingFingerprint = null }) { Text("Not now") }
            }
        )
    }


    if (showClearPairing) {
        AlertDialog(
            onDismissRequest = { showClearPairing = false },
            title = { Text("Clear this phone’s saved pairing?") },
            text = { Text("This disconnects this phone and clears its local encrypted credentials. It does not revoke other paired devices from the relay session.") },
            confirmButton = {
                TextButton(onClick = {
                    DeviceLinkManager.disconnect(context, clearSavedCredentials = true)
                    connected = false
                    peers = emptyList()
                    pairingCode = ""
                    status = "Disconnected and this phone’s saved credentials were cleared."
                    showClearPairing = false
                }) { Text("Clear local pairing") }
            },
            dismissButton = { TextButton(onClick = { showClearPairing = false }) { Text("Cancel") } }
        )
    }
}
