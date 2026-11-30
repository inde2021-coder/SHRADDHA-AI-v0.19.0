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
import `in`.shraddha.ai.link.WorkflowProgressSnapshot
import `in`.shraddha.ai.link.WorkflowSyncEnvelope
import kotlinx.coroutines.launch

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

@Composable
fun DeviceCenterScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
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
    var incomingTask by remember { mutableStateOf<IncomingTaskHandoff?>(null) }
    var workflowProgress by remember { mutableStateOf(WorkflowProgressSnapshot.load(context)) }
    val recoveryPrefs = remember(context) { context.getSharedPreferences("office_recovery_picker_v1", Context.MODE_PRIVATE) }
    var recoveryPickerStatus by remember { mutableStateOf(recoveryPrefs.getString("status", "Recovery list अभी request नहीं की गई है।") ?: "Recovery list अभी request नहीं की गई है।") }
    var pendingRecoveryActionId by remember { mutableStateOf(recoveryPrefs.getString("action_id", "").orEmpty()) }
    var pendingRecoveryPeerId by remember { mutableStateOf(recoveryPrefs.getString("peer_id", "").orEmpty()) }

    DisposableEffect(context) {
        DeviceLinkManager.initialize(context)
        DeviceLinkManager.onStatus = { message ->
            mainHandler.post {
                status = message
                if (message.contains("Secure relay connected", ignoreCase = true) ||
                    message.startsWith("Connected •")) connected = true
                if (message.startsWith("Disconnected") || message.startsWith("Relay error") || message.contains("User disconnected", ignoreCase = true)) {
                    connected = false
                    if (pendingRecoveryActionId.isNotBlank()) {
                        recoveryPickerStatus = "Connection टूटने के कारण acknowledgement नहीं मिला। परिणाम अनिश्चित है; Windows PC पर recovery list जाँचें और बिना जाँच request दोबारा न भेजें।"
                        recoveryPrefs.edit().remove("action_id").remove("peer_id").putString("status", recoveryPickerStatus).apply()
                        pendingRecoveryActionId = ""
                        pendingRecoveryPeerId = ""
                    }
                }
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
                        status = if (message.optBoolean("accepted")) {
                            "Paired device ने task handoff स्वीकार किया: " + message.optString("note").take(300)
                        } else {
                            "Paired device ने task handoff अस्वीकार किया: " + message.optString("note").take(300)
                        }
                    }
                    "workflow_sync" -> {
                        val sender = message.optString("fromDeviceId")
                        val envelope = runCatching { WorkflowSyncEnvelope.parse(message.toString()) }.getOrNull()
                        if (sender.isBlank() || !DeviceLinkManager.isE2ETrusted(sender) || envelope == null ||
                            envelope.messageId != message.optString("requestId")) {
                            status = "Untrusted or malformed workflow progress update ignored."
                        } else {
                            val next = runCatching { WorkflowProgressSnapshot.fromEnvelope(envelope) }.getOrNull()
                            if (next != null && next.supersedes(workflowProgress)) {
                                workflowProgress = next
                                WorkflowProgressSnapshot.save(context, next)
                                status = "Windows workflow update saved • ${next.completedSteps}/${next.totalSteps} steps • ${next.status}"
                            }
                        }
                    }
                    "remote_action_result" -> {
                        val actionKind = message.optString("actionKind")
                        val resultActionId = message.optString("actionId")
                        val resultPeerId = message.optString("fromDeviceId")
                        if (actionKind == "office_workflow_recoveries") {
                            if (`in`.shraddha.ai.link.RecoveryPickerAckPolicy.matches(
                                    pendingRecoveryActionId, pendingRecoveryPeerId, resultActionId, resultPeerId
                                )) {
                                val detail = message.optString("result").take(1200)
                                if (message.optBoolean("ok", false) && RecoveryPickerPreviewPolicy.isFinalResponse(detail)) {
                                    recoveryPickerStatus = RecoveryPickerPreviewPolicy.summarize(detail)
                                    pendingRecoveryActionId = ""
                                    pendingRecoveryPeerId = ""
                                    recoveryPrefs.edit().remove("action_id").remove("peer_id")
                                        .putString("status", recoveryPickerStatus).apply()
                                } else if (message.optBoolean("ok", false)) {
                                    recoveryPickerStatus = "Windows पर Recovery list खुल गई है। वहाँ workflow चुनें; चयनित preview आने तक प्रतीक्षा करें।"
                                    recoveryPrefs.edit().putString("status", recoveryPickerStatus).apply()
                                } else {
                                    recoveryPickerStatus = "Windows recovery list नहीं खुली: $detail"
                                    pendingRecoveryActionId = ""
                                    pendingRecoveryPeerId = ""
                                    recoveryPrefs.edit().remove("action_id").remove("peer_id")
                                        .putString("status", recoveryPickerStatus).apply()
                                }
                                status = recoveryPickerStatus
                            }
                            return@post
                        }
                        val rawResult = message.optString("result")
                        val browserResult = if (actionKind == "browser_workflow" && rawResult.startsWith("BROWSER_WORKFLOW:")) {
                            runCatching { org.json.JSONObject(rawResult.removePrefix("BROWSER_WORKFLOW:")) }.getOrNull()
                        } else null
                        val officeResult = if (actionKind in setOf("office_workflow", "office_workflow_resume")) {
                            runCatching { org.json.JSONObject(rawResult) }.getOrNull()
                        } else null
                        if (browserResult != null) {
                            val browserStatus = browserResult.optString("status", "unknown")
                            val completed = browserResult.optInt("completed_steps", browserResult.optInt("next_step", 0)).coerceIn(0, 30)
                            val total = browserResult.optInt("total_steps", completed).coerceIn(completed, 30)
                            val remaining = browserResult.optInt("remaining_steps", total - completed).coerceIn(0, 30)
                            val outputs = browserResult.optJSONObject("outputs")
                            val outputSummary = outputs?.let { values ->
                                values.keys().asSequence().take(5).map { key ->
                                    "$key: " + values.optString(key).take(100)
                                }.joinToString(" • ")
                            }.orEmpty()
                            status = when (browserStatus) {
                                "completed" -> "Windows browser workflow पूरा हुआ • $completed/$total steps complete"
                                "paused" -> "Windows browser workflow review पर रुका • $completed/$total steps • $remaining बाकी • वही plan दोबारा भेजकर resume करें"
                                "failed" -> "Windows browser workflow असफल हुआ • $completed/$total steps • $remaining बाकी • वही plan review करके resume करें"
                                "cancelled" -> "Windows browser workflow cancel हुआ • $completed/$total steps"
                                else -> "Windows browser workflow status: $browserStatus • $completed/$total steps"
                            } + (if (outputSummary.isNotBlank()) " • Results: $outputSummary" else "") +
                                (if (!message.optBoolean("ok", false)) " • Action completed नहीं माना गया" else "")
                        } else if (officeResult != null) {
                            val officeStatus = officeResult.optString("status", "unknown")
                            val completed = officeResult.optInt("completed_steps", 0).coerceIn(0, 30)
                            val total = officeResult.optInt("total_steps", completed).coerceIn(completed, 30)
                            val remaining = officeResult.optInt("remaining_steps", (total - completed)).coerceIn(0, 30)
                            val recoveryId = officeResult.optString("recovery_id").take(64)
                            val nextStep = officeResult.optString("next_step").take(64)
                            val recoverable = officeResult.optBoolean("recoverable", officeStatus == "interrupted")
                            val outputs = officeResult.optJSONArray("outputs")
                            val outputNames = buildList {
                                if (outputs != null) {
                                    for (index in 0 until minOf(outputs.length(), 8)) {
                                        val item = outputs.optJSONObject(index) ?: continue
                                        val name = item.optString("file_name").take(100)
                                        if (name.isNotBlank()) add(name + if (item.optBoolean("verified")) " ✓" else " • verify pending")
                                    }
                                }
                            }
                            val detail = officeResult.optString("message", "").take(700)
                            status = when (officeStatus) {
                                "completed" -> "Windows Office workflow पूरा हुआ • $completed/$total steps complete • outputs verified"
                                "interrupted" -> "Windows Office workflow रुका • $completed/$total steps पूरे • $remaining बाकी • Windows Recovery से resume करें"
                                "cancelled" -> "Windows Office workflow cancel हुआ • $completed/$total steps पूरे • कोई completion claim नहीं"
                                else -> "Windows Office workflow result received • status: $officeStatus • $completed/$total steps"
                            } + (if (nextStep.isNotBlank()) " • अगला: $nextStep" else "") +
                                (if (recoverable && recoveryId.isNotBlank()) " • Recovery ID: $recoveryId" else "") +
                                (if (outputNames.isNotEmpty()) " • Outputs: " + outputNames.joinToString(", ") else "") +
                                (if (detail.isNotBlank()) " • $detail" else "")
                        } else {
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
                            status = "$state • outcome: $outcome • automatic retry: $retry • " + rawResult.take(4000)
                        }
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
            Text("OFFICE RECOVERY PICKER", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(recoveryPickerStatus, color = colors.textSecondary, fontSize = 12.sp)
            Text("फोन पर केवल सीमित recovery summary आती है। विस्तृत preview, document paths/content और retry/execute approval Windows PC पर ही रहते हैं।", color = colors.textTertiary, fontSize = 10.sp)
        }

        WorkflowProgressCard(
            workflowProgress,
            connected,
            onResume = {
                workflowProgress?.takeIf { it.recoverable }?.let { snapshot ->
                    commandText = "office workflow resume ${snapshot.runId}"
                    status = "Exact recovery ID command तैयार है। Send command दबाने पर Windows recovery preview खुलेगा; Windows local approval आवश्यक रहेगा।"
                }
            },
            onOpenRecoveryList = {
                commandText = "office workflow recoveries"
                status = "Recovery list command तैयार है। Send command दबाने पर Windows पर local recovery list खुलेगी।"
            }
        )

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
                            onClick = { selectedPeerId = peer.id },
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
                            PcCommandInterpreter.parse(commandText).onSuccess { action ->
                                busy = true
                                val actionId = java.util.UUID.randomUUID().toString().replace("-", "")
                                val isRecoveryList = action.optString("kind") == "office_workflow_recoveries"
                                if (isRecoveryList) {
                                    pendingRecoveryActionId = actionId
                                    pendingRecoveryPeerId = peer.id
                                    recoveryPickerStatus = "Windows PC को सुरक्षित request भेजी जा रही है…"
                                    recoveryPrefs.edit().putString("action_id", actionId).putString("peer_id", peer.id).putString("status", recoveryPickerStatus).commit()
                                }
                                val sent = DeviceLinkManager.sendActionWithId(peer.id, actionId, action)
                                if (!sent && isRecoveryList) {
                                    pendingRecoveryActionId = ""
                                    pendingRecoveryPeerId = ""
                                    recoveryPickerStatus = "Request भेजने में विफल। Connection और trusted pairing जाँचें।"
                                    recoveryPrefs.edit().remove("action_id").remove("peer_id").putString("status", recoveryPickerStatus).apply()
                                }
                                status = if (sent) {
                                    if (isRecoveryList) "Recovery list request भेजी गई। Windows acknowledgement की प्रतीक्षा है।"
                                    else "Command सुरक्षित रूप से भेजा गया। PC पर approval/परिणाम देखें।"
                                } else "Command नहीं भेजा गया। PC online और remote approval जाँचें।"
                                busy = false
                            }.onFailure { status = it.message ?: "यह command समझ नहीं आया।" }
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
                    text = "Send encrypted task handoff",
                    onClick = {
                        val steps = taskSteps.lineSequence().map(String::trim).filter(String::isNotBlank).take(12).toList()
                        val sent = DeviceLinkManager.sendTaskHandoff(peer.id, taskTitle, taskDescription, steps)
                        status = if (sent) "Task handoff securely sent; paired device must review and accept it."
                            else "Task नहीं भेजा गया। Title, description और secure connection जाँचें।"
                        if (sent) { taskTitle = ""; taskDescription = ""; taskSteps = "" }
                    },
                    enabled = connected && peer.online && peerTrusted && taskTitle.isNotBlank() && taskDescription.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("हर task encrypted peer channel पर भेजा जाता है और 15 मिनट में expire होता है। Receiver को अलग से accept/reject करना होगा; इससे कोई task अपने-आप execute नहीं होता।", color = colors.textSecondary, fontSize = 10.sp)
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
