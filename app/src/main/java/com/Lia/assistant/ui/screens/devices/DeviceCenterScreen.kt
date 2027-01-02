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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.Lia.assistant.ui.screens.phone.PairedPhoneVoiceCallCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.future.ProactiveConversationHandoff
import `in`.shraddha.ai.future.WellbeingCheckInStore
import `in`.shraddha.ai.future.WellbeingSettingsProposalHandoff
import `in`.shraddha.ai.operator.CommandExecutionJournal
import `in`.shraddha.ai.operator.CommandExecutionJournalStartup
import `in`.shraddha.ai.operator.CommandStepState
import `in`.shraddha.ai.operator.CommandTaskStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.navigationBarsPadding

private fun deviceUi(isEnglishUi: Boolean, hindi: String, english: String): String = if (isEnglishUi) english else hindi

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
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val assistantName = NovaPreferences.getString(
        context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
    ).trim().ifBlank { AssistantBrand.FULL_NAME }

    var baseUrl by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(deviceUi(isEnglishUi, "इस फोन का कोई live relay status अभी उपलब्ध नहीं है।", "No live relay status is available on this phone yet.")) }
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
    var showWellbeingShareConfirmation by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pcCommandJournal = remember(context) { CommandExecutionJournal(context.applicationContext) }
    var pcWorkflowActive by remember { mutableStateOf(false) }
    var pcWorkflowPaused by remember { mutableStateOf(false) }
    var pcWorkflowCancelled by remember { mutableStateOf(false) }
    var pcWorkflowProgress by remember { mutableStateOf("") }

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
                            status = deviceUi(isEnglishUi, "Windows PC से offline translation प्राप्त हुआ।", "Offline translation received from the Windows PC.")
                        } else status = "Offline translation नहीं हुआ: " + message.optString("error").take(400)
                    }
                    "wellbeing_settings_proposal" -> {
                        status = deviceUi(isEnglishUi, "Paired device ने wellbeing settings भेजी हैं। स्वीकार करने से पहले विवरण देखें।", "The paired device sent wellbeing settings. Review the details before accepting.")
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
                            status = deviceUi(isEnglishUi, "नया encrypted task handoff आया है। स्वीकार करने से पहले विवरण जाँचें।", "A new encrypted task handoff arrived. Review its details before accepting.")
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
                    "proactive_return" -> {
                        val prompt = message.optString("prompt")
                        status = if (prompt.isNotBlank() && prompt.length <= 1_200) {
                            "Windows suggestion received. Tap its notification to review it in Chat; it will not be sent automatically."
                        } else {
                            "Windows suggestion was invalid and has been discarded."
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
            putExtra(RecognizerIntent.EXTRA_PROMPT, deviceUi(isEnglishUi, "Shraddha AI को PC command बोलें", "Speak a PC command to Shraddha AI"))
        }
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            commandText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (commandText.isBlank()) status = deviceUi(isEnglishUi, "आवाज़ समझ नहीं आई। फिर से बोलें या लिखें।", "Could not understand the voice input. Speak again or type your command.")
        }
    }
    val selectedPeer = peers.firstOrNull { it.id == selectedPeerId }
    val peerTrusted = selectedPeerId.isNotBlank() && DeviceLinkManager.isE2ETrusted(selectedPeerId)

    Column(
        modifier = Modifier.fillMaxSize().nightSky()
            .navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PairedPhoneVoiceCallCard()

        NovaTopBar(
            title = deviceUi(isEnglishUi, "PC कंट्रोल सेंटर", "PC Control Center"),
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = deviceUi(isEnglishUi, "वापस", "Back"), tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Devices, contentDescription = null, tint = colors.accent)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(
                        "$assistantName • ${deviceUi(isEnglishUi, "PC कंट्रोल", "PC Control")}",
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        deviceUi(isEnglishUi, "सुरक्षित रिमोट एक्सेस • इंटरनेट के ज़रिए भी कनेक्शन", "Secure remote access • internet connection supported"),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(status, color = if (connected) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 12.sp)
            Text(
                deviceUi(isEnglishUi, "पहले PC पेयर करें। PC पर Remote Control चालू रखें और हर कार्रवाई की स्थानीय अनुमति आवश्यक है।", "Pair your PC first. Keep Remote Control enabled on the PC; every action requires local approval."),
                color = colors.textSecondary, fontSize = 12.sp
            )
        }

        NovaGlassCard {
            Text(deviceUi(isEnglishUi, "डिवाइस पेयर करें या सेशन से जुड़ें", "Pair a device or join a session"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            NovaTextField(value = baseUrl, onValueChange = { baseUrl = it.trim() }, modifier = Modifier.fillMaxWidth(), placeholder = "https://your-secure-relay.example.com")
            NovaTextField(value = deviceName, onValueChange = { deviceName = it.take(80) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "इस डिवाइस का नाम", "Device name"))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(
                    text = if (busy) deviceUi(isEnglishUi, "कनेक्ट हो रहा है…", "Connecting…") else "सेशन बनाएँ",
                    onClick = {
                        if (!baseUrl.trim().startsWith("https://")) {
                            status = deviceUi(isEnglishUi, "केवल HTTPS relay URL स्वीकार किया जाता है।", "Only HTTPS relay URLs are accepted.")
                        } else if (deviceName.isBlank()) {
                            status = deviceUi(isEnglishUi, "इस डिवाइस का नाम लिखें।", "Enter a name for this device.")
                        } else {
                            busy = true
                            DeviceLinkManager.createSession(context, baseUrl.trim(), deviceName.trim()) { result ->
                                mainHandler.post {
                                    result.onSuccess { pair ->
                                        pairingCode = pair.code
                                        connected = true
                                        status = deviceUi(isEnglishUi, "सेशन बन गया। नीचे दिए कोड से अपना Windows companion पेयर करें।", "Session created. Pair your Windows companion using the code below.")
                                    }.onFailure { status = it.message ?: deviceUi(isEnglishUi, "सुरक्षित सेशन नहीं बन सका।", "Could not create a secure session.") }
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
                    text = deviceUi(isEnglishUi, "पुनर्स्थापित करें", "Restore pairing"),
                    onClick = {
                        busy = true
                        DeviceLinkManager.restore(context) { result ->
                            mainHandler.post {
                                result.onSuccess { pairingCode = it.code; connected = true; status = deviceUi(isEnglishUi, "सेव की गई डिवाइस पेयरिंग वापस मिल गई।", "Saved device pairing restored.") }
                                    .onFailure { status = it.message ?: deviceUi(isEnglishUi, "कोई सेव की गई पेयरिंग उपलब्ध नहीं है।", "No saved pairing is available.") }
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
                Text(deviceUi(isEnglishUi, "पेयरिंग कोड", "Pairing code"), color = colors.textTertiary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(pairingCode, color = colors.accent, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                NovaButton(
                    text = deviceUi(isEnglishUi, "पेयरिंग कोड कॉपी करें", "Copy pairing code"),
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Device pairing code", pairingCode))
                        status = deviceUi(isEnglishUi, "पेयरिंग कोड कॉपी हो गया। इसे केवल उसी डिवाइस के साथ साझा करें जिसे पेयर करना है।", "Pairing code copied. Share it only with the device you intend to pair.")
                    },
                    type = NovaButtonType.SECONDARY
                )
            }
            NovaTextField(value = joinCode, onValueChange = { joinCode = it.filter(Char::isLetterOrDigit).take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "जुड़ने के लिए पेयरिंग कोड लिखें", "Enter pairing code to join"))
            NovaButton(
                text = deviceUi(isEnglishUi, "मौजूदा सेशन से जुड़ें", "Join existing session"),
                onClick = {
                    if (!baseUrl.trim().startsWith("https://") || joinCode.isBlank() || deviceName.isBlank()) {
                        status = deviceUi(isEnglishUi, "HTTPS relay URL, डिवाइस का नाम और पेयरिंग कोड आवश्यक हैं।", "HTTPS relay URL, device name, and pairing code are required.")
                    } else {
                        busy = true
                        DeviceLinkManager.joinSession(context, baseUrl.trim(), deviceName.trim(), joinCode.trim()) { result ->
                            mainHandler.post {
                                result.onSuccess { connected = true; status = deviceUi(isEnglishUi, "सेशन से जुड़ गए। दूसरे डिवाइस के fingerprint सत्यापन की प्रतीक्षा है।", "Session joined. Waiting for verification of the other device’s fingerprint.") }
                                    .onFailure { status = it.message ?: deviceUi(isEnglishUi, "सेशन से जुड़ना संभव नहीं हुआ।", "Could not join the session.") }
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
            Text(deviceUi(isEnglishUi, "पेयर किए गए डिवाइस", "Paired devices"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            if (peers.isEmpty()) {
                Text(deviceUi(isEnglishUi, "Relay ने अभी किसी पेयर किए गए डिवाइस की जानकारी नहीं दी है। Companion चालू रखें और रीफ़्रेश या दोबारा कनेक्ट करें।", "The relay has not reported any paired devices yet. Keep the companion running, then refresh or reconnect."), color = colors.textSecondary, fontSize = 12.sp)
            } else {
                peers.forEach { peer ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(peer.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(peer.id, color = colors.textTertiary, fontSize = 12.sp)
                            Text(if (peer.online) deviceUi(isEnglishUi, "ऑनलाइन", "Online") else deviceUi(isEnglishUi, "ऑफ़लाइन", "Offline"), color = if (peer.online) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 12.sp)
                        }
                        NovaButton(
                            text = if (selectedPeerId == peer.id) deviceUi(isEnglishUi, "चुना गया", "Selected") else deviceUi(isEnglishUi, "चुनें", "Select"),
                            onClick = { selectedPeerId = peer.id },
                            type = if (selectedPeerId == peer.id) NovaButtonType.PRIMARY else NovaButtonType.SECONDARY
                        )
                    }
                }
            }
        }

        selectedPeer?.let { peer ->
            NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
                Text(deviceUi(isEnglishUi, "कनेक्टेड डिवाइस", "Connected devices"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(peer.name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (peerTrusted) deviceUi(isEnglishUi, "सुरक्षित लिंक सत्यापित", "Secure link verified") else deviceUi(isEnglishUi, "पहले दोनों devices पर एक जैसा security fingerprint verify करें।", "First verify that the security fingerprint matches on both devices."),
                    color = if (peerTrusted) Color(0xFF58D6A5) else colors.textSecondary, fontSize = 12.sp
                )
                NovaButton(
                    text = deviceUi(isEnglishUi, "वेलबीइंग चेक-इन सेटिंग्स साझा करें", "Share wellbeing check-in settings"),
                    onClick = { showWellbeingShareConfirmation = true },
                    enabled = connected && peer.online && peerTrusted,
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                NovaButton(
                    text = deviceUi(isEnglishUi, "PC कंट्रोल का अनुरोध करें", "Request PC control"),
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
                    placeholder = "जैसे: Open Notepad; double click at 50,40; drag text File A to Folder B; select dropdown Country to India; swipe up; read screen"
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NovaButton(
                        text = deviceUi(isEnglishUi, "🎙 बोलें", "🎙 Speak"),
                        onClick = { speechLauncher.launch(speechIntent) },
                        modifier = Modifier.weight(1f),
                        type = NovaButtonType.SECONDARY,
                        enabled = connected && peer.online && peerTrusted
                    )
                    NovaButton(
                        text = if (busy) deviceUi(isEnglishUi, "कार्यप्रवाह चल रहा है…", "Workflow running…") else deviceUi(isEnglishUi, "कमांड भेजें", "Send command"),
                        onClick = {
                            PcCommandInterpreter.parsePlan(commandText).onSuccess { actions ->
                                val supportedPcActions = setOf(
                                    "tap", "double_click", "right_click", "swipe", "scroll", "key_press", "back", "home", "type",
                                    "click_text", "ocr", "ocr_click", "ocr_double_click", "ocr_right_click", "ocr_drag", "file_list", "file_read", "file_search",
                                    "file_write", "file_open", "folder_create", "folder_open", "file_manage",
                                    "offline_chat", "code_assistant", "open_app", "media_control",
                                    "system_control", "screenshot", "hardware_status", "clipboard_transform", "web_search", "browser_open", "browser_fill", "browser_choice"
                                )
                                val unsupported = actions.map { it.optString("kind") }
                                    .filterNot { it in supportedPcActions }.distinct()
                                if (unsupported.isNotEmpty()) {
                                    status = deviceUi(isEnglishUi, "इस PC companion build में ये action अभी उपलब्ध नहीं हैं: ${unsupported.joinToString()}। कोई command नहीं भेजी गई।", "These actions are not available in this PC companion build: ${unsupported.joinToString()}. No command was sent.")
                                    return@onSuccess
                                }
                                if (!CommandExecutionJournalStartup.isReady()) {
                                    status = deviceUi(isEnglishUi, "Secure command journal अभी तैयार नहीं है। कोई PC action नहीं भेजा गया।", "Secure command journal is not ready. No PC action was sent.")
                                    return@onSuccess
                                }
                                val plan = runCatching {
                                    pcCommandJournal.createPlanIfNew(
                                        commandText,
                                        actions.mapIndexed { index, action ->
                                            CommandTaskStep(
                                                id = "pc_step_$index",
                                                capability = "windows_companion",
                                                action = action.optString("kind")
                                            )
                                        }
                                    )
                                }.getOrNull()
                                if (plan == null) {
                                    status = deviceUi(isEnglishUi, "यह command हाल में चल चुका है या पिछला side effect unresolved है। पहले PC की स्थिति जाँचें; duplicate action नहीं भेजा गया।", "This command ran recently or its previous side effect is unresolved. Check the PC state first; no duplicate action was sent.")
                                    return@onSuccess
                                }
                                busy = true
                                pcWorkflowActive = true
                                pcWorkflowPaused = false
                                pcWorkflowCancelled = false
                                pcWorkflowProgress = "0/${actions.size}"
                                val targetPeer = peer.id
                                scope.launch {
                                    var completed = 0
                                    var stopped = false
                                    for ((index, action) in actions.withIndex()) {
                                        while (pcWorkflowPaused && !pcWorkflowCancelled) delay(100)
                                        if (pcWorkflowCancelled) {
                                            status = deviceUi(isEnglishUi, "PC workflow रद्द किया गया। आगे का कोई step नहीं भेजा गया।", "PC workflow cancelled. No further step was sent.")
                                            stopped = true
                                            break
                                        }
                                        val stepId = "pc_step_$index"
                                        val claimed = withContext(Dispatchers.IO) {
                                            pcCommandJournal.markRunning(plan.id, stepId) != null
                                        }
                                        if (!claimed) {
                                            status = deviceUi(isEnglishUi, "Step ${index + 1} का durable claim नहीं बना। कोई action dispatch नहीं किया गया।", "Could not create a durable claim for step ${index + 1}. No action was dispatched.")
                                            stopped = true
                                            break
                                        }
                                        pcWorkflowProgress = "${index + 1}/${actions.size}"
                                        status = deviceUi(isEnglishUi, "PC workflow step ${index + 1}/${actions.size}: PC की local approval और authenticated result की प्रतीक्षा…", "PC workflow step ${index + 1}/${actions.size}: waiting for local PC approval and authenticated result…")
                                        val result = withContext(Dispatchers.IO) {
                                            DeviceLinkManager.sendActionAndAwaitResult(targetPeer, action, 45_000)
                                        }
                                        if (result == null) {
                                            withContext(Dispatchers.IO) {
                                                pcCommandJournal.finish(plan.id, stepId, CommandStepState.UNCERTAIN, "result_unknown")
                                            }
                                            status = deviceUi(isEnglishUi, "Step ${index + 1} का result नहीं मिला। स्थिति अनिश्चित है; अगला step नहीं भेजा गया।", "No result received for step ${index + 1}. Outcome is uncertain; no next step was sent.")
                                            stopped = true
                                            break
                                        }
                                        if (!result.ok) {
                                            val uncertain = result.outcome in setOf("REVIEW_REQUIRED", "UNCERTAIN_TIMEOUT")
                                            withContext(Dispatchers.IO) {
                                                pcCommandJournal.finish(
                                                    plan.id, stepId,
                                                    if (uncertain) CommandStepState.UNCERTAIN else CommandStepState.FAILED,
                                                    if (uncertain) "result_unverified" else "action_failed"
                                                )
                                            }
                                            status = when (result.outcome) {
                                                "REVIEW_REQUIRED" -> deviceUi(isEnglishUi, "Step ${index + 1} पर PC evidence मिला, लेकिन Android independent verification उपलब्ध नहीं है। REVIEW REQUIRED; workflow रोक दिया।", "PC evidence was received for step ${index + 1}, but Android cannot independently verify it. REVIEW REQUIRED; workflow stopped.")
                                                "UNCERTAIN_TIMEOUT" -> deviceUi(isEnglishUi, "Step ${index + 1} का outcome unknown है। Target PC जाँचें; workflow रोक दिया और retry नहीं किया।", "Outcome of step ${index + 1} is unknown. Check the target PC; workflow stopped and was not retried.")
                                                else -> deviceUi(isEnglishUi, "Step ${index + 1} असफल या unverified है: ${result.result.take(240)}. आगे के steps नहीं भेजे गए।", "Step ${index + 1} failed or is unverified: ${result.result.take(240)}. No further steps were sent.")
                                            }
                                            stopped = true
                                            break
                                        }
                                        val saved = withContext(Dispatchers.IO) {
                                            pcCommandJournal.finish(plan.id, stepId, CommandStepState.SUCCEEDED, "authenticated_pc_result") != null
                                        }
                                        if (!saved) {
                                            status = deviceUi(isEnglishUi, "Step ${index + 1} का result आया, लेकिन journal में सुरक्षित नहीं हुआ। आगे का step नहीं भेजा गया।", "A result arrived for step ${index + 1}, but it was not saved to the journal. No next step was sent.")
                                            stopped = true
                                            break
                                        }
                                        completed++
                                        status = "Step ${completed}/${actions.size}: authenticated PC result received — ${result.result.take(220)}"
                                    }
                                    if (stopped || pcWorkflowCancelled) {
                                        withContext(Dispatchers.IO) { pcCommandJournal.cancelPending(plan.id) }
                                    }
                                    if (!stopped && completed == actions.size) {
                                        status = deviceUi(isEnglishUi, "PC workflow के सभी ${actions.size} steps के authenticated results मिल गए। यह companion report है, independent visual verification नहीं।", "Authenticated results were received for all ${actions.size} PC workflow steps. This is a companion report, not independent visual verification.")
                                    }
                                    busy = false
                                    pcWorkflowActive = false
                                    pcWorkflowPaused = false
                                    pcWorkflowCancelled = false
                                    pcWorkflowProgress = ""
                                }
                            }.onFailure { status = it.message ?: deviceUi(isEnglishUi, "यह PC workflow समझ नहीं आया।", "Could not understand this PC workflow.") }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = connected && peer.online && peerTrusted && !busy && commandText.isNotBlank()
                    )
                }
                if (pcWorkflowActive) {
                    Text(deviceUi(isEnglishUi, "PC कार्यप्रवाह • $pcWorkflowProgress", "PC workflow • $pcWorkflowProgress"), color = colors.accent, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NovaButton(
                            text = if (pcWorkflowPaused) deviceUi(isEnglishUi, "फिर शुरू करें", "Resume") else deviceUi(isEnglishUi, "रोकें", "Pause"),
                            onClick = { pcWorkflowPaused = !pcWorkflowPaused },
                            modifier = Modifier.weight(1f),
                            type = NovaButtonType.SECONDARY,
                            enabled = !pcWorkflowCancelled
                        )
                        NovaButton(
                            text = deviceUi(isEnglishUi, "रद्द करें", "Cancel"),
                            onClick = { pcWorkflowCancelled = true; pcWorkflowPaused = false },
                            modifier = Modifier.weight(1f),
                            type = NovaButtonType.SECONDARY,
                            enabled = !pcWorkflowCancelled
                        )
                    }
                }
                Text(deviceUi(isEnglishUi, "टास्क भेजें • एंड्रॉइड ↔ विंडोज़", "Send task • Android ↔ Windows"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                NovaTextField(value = taskTitle, onValueChange = { taskTitle = it.take(120) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "टास्क का शीर्षक", "Task title"))
                NovaTextField(value = taskDescription, onValueChange = { taskDescription = it.take(3000) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "टास्क का विवरण", "Task description"))
                NovaTextField(value = taskSteps, onValueChange = { taskSteps = it.take(3600) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "चरण (हर लाइन में एक, अधिकतम 12)", "Steps (one per line, up to 12)"))
                NovaButton(
                    text = deviceUi(isEnglishUi, "एन्क्रिप्टेड टास्क भेजें", "Send encrypted task"),
                    onClick = {
                        val steps = taskSteps.lineSequence().map(String::trim).filter(String::isNotBlank).take(12).toList()
                        val sent = DeviceLinkManager.sendTaskHandoff(peer.id, taskTitle, taskDescription, steps)
                        status = if (sent) deviceUi(isEnglishUi, "टास्क सुरक्षित रूप से भेजा गया। पेयर किया डिवाइस इसकी समीक्षा करके स्वीकार करे।", "Task sent securely. The paired device must review and accept it.")
                            else deviceUi(isEnglishUi, "टास्क नहीं भेजा गया। शीर्षक, विवरण और सुरक्षित कनेक्शन जाँचें।", "Task was not sent. Check the title, description, and secure connection.")
                        if (sent) { taskTitle = ""; taskDescription = ""; taskSteps = "" }
                    },
                    enabled = connected && peer.online && peerTrusted && taskTitle.isNotBlank() && taskDescription.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(deviceUi(isEnglishUi, "हर टास्क एन्क्रिप्टेड डिवाइस चैनल से भेजा जाता है और 15 मिनट में समाप्त हो जाता है। दूसरे डिवाइस पर इसे अलग से स्वीकार या अस्वीकार करना होगा; कोई टास्क अपने-आप नहीं चलता।", "Each task is sent over an encrypted device channel and expires after 15 minutes. It must be separately accepted or declined on the other device; no task runs automatically."), color = colors.textSecondary, fontSize = 12.sp)
                Text(deviceUi(isEnglishUi, "ऑफ़लाइन अनुवाद • WINDOWS PC", "OFFLINE TRANSLATION • WINDOWS PC"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                NovaTextField(value = translationInput, onValueChange = { translationInput = it.take(5000) }, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "अनुवाद के लिए टेक्स्ट लिखें (अधिकतम 5000 अक्षर)", "Enter text to translate (up to 5,000 characters)"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaTextField(value = translationSource, onValueChange = { translationSource = it.trim().lowercase().take(2) }, modifier = Modifier.weight(1f), placeholder = deviceUi(isEnglishUi, "मूल भाषा कोड: hi", "Source language code: hi"))
                    NovaTextField(value = translationTarget, onValueChange = { translationTarget = it.trim().lowercase().take(2) }, modifier = Modifier.weight(1f), placeholder = deviceUi(isEnglishUi, "अनुवाद भाषा कोड: mr", "Target language code: mr"))
                }
                NovaButton(text = if (translationBusy) deviceUi(isEnglishUi, "अनुवाद हो रहा है…", "Translating…") else deviceUi(isEnglishUi, "पेयर किए PC पर अनुवाद करें", "Translate on paired PC"), onClick = {
                    val requestId = DeviceLinkManager.requestPcTranslation(peer.id, translationInput, translationSource, translationTarget)
                    translationBusy = requestId != null
                    status = if (requestId != null) deviceUi(isEnglishUi, "अनुवाद अनुरोध सुरक्षित रूप से भेजा गया। Windows PC की अनुमति आवश्यक है।", "Translation request sent securely. Windows PC approval is required.")
                        else deviceUi(isEnglishUi, "Request नहीं भेजा गया। Language codes hi/en/mr/sa, connection और text जाँचें।", "Request was not sent. Check language codes hi/en/mr/sa, the connection, and the text.")
                }, enabled = connected && peer.online && peerTrusted && !translationBusy && translationInput.isNotBlank() && translationSource != translationTarget, modifier = Modifier.fillMaxWidth())
                if (translationOutput.isNotBlank()) {
                    NovaTextField(value = translationOutput, onValueChange = {}, modifier = Modifier.fillMaxWidth(), placeholder = deviceUi(isEnglishUi, "अनुवाद का परिणाम यहाँ दिखेगा", "Translation result will appear here"))
                    NovaButton(text = deviceUi(isEnglishUi, "अनुवाद कॉपी करें", "Copy translation"), onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Shraddha translation", translationOutput))
                        status = deviceUi(isEnglishUi, deviceUi(isEnglishUi, "अनुवाद कॉपी हो गया।", "Translation copied."), "Translation copied.")
                    }, type = NovaButtonType.SECONDARY)
                }
                Text(
                    "बोलकर या लिखकर PC चलाएँ। AKKPS आवाज़ के उदाहरण: “akkps map inspect”, “akkps awd add Drying events button Add row”, “akkps autocomplete Village search Jabalpur choose Jabalpur”, “akkps map draw Draw polygon”. Text में autocomplete के लिए “akkps autocomplete Village | Jabalpur | Jabalpur” और boundary reopen के लिए “akkps boundary reopen BOUNDARY-ID” लिखें। AWD fill JSON text command से दें। हर action पर Windows PC की अलग अनुमति जरूरी है।",
                    color = colors.textSecondary, fontSize = 12.sp
                )
            }
        }

        NovaGlassCard {
            Text(deviceUi(isEnglishUi, "सेशन की सुरक्षा", "Session security"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            NovaButton(
                text = deviceUi(isEnglishUi, "डिस्कनेक्ट करें (पेयरिंग सेव रखें)", "Disconnect (keep pairing saved)"),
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
                text = deviceUi(isEnglishUi, "इस फोन की सेव पेयरिंग मिटाएँ", "Clear this phone’s saved pairing"),
                onClick = { showClearPairing = true },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.TEXT
            )
        }
    }

    incomingTask?.let { task ->
        AlertDialog(
            onDismissRequest = { incomingTask = null },
            title = { Text(deviceUi(isEnglishUi, "आए हुए टास्क की समीक्षा करें", "Review incoming task")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(task.title, fontWeight = FontWeight.Bold)
                    Text(task.description)
                    if (task.steps.isNotEmpty()) {
                        Text(deviceUi(isEnglishUi, "चरण", "Steps"), fontWeight = FontWeight.SemiBold)
                        task.steps.forEachIndexed { index, step -> Text((index + 1).toString() + ". " + step) }
                    }
                    Text(deviceUi(isEnglishUi, "यह केवल टास्क भेजने की प्रक्रिया है। स्वीकार करने से कोई कार्रवाई अपने-आप शुरू नहीं होगी।", "This only sends a task. Accepting it will not start any action automatically."))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sent = DeviceLinkManager.respondTaskHandoff(task.fromDeviceId, task.taskId, true, "Reviewed and accepted")
                    status = if (sent) "Task handoff accepted; no automatic execution was started."
                        else deviceUi(isEnglishUi, "Task acceptance response नहीं भेजा जा सका।", "Could not send the task acceptance response.")
                    incomingTask = null
                }) { Text(deviceUi(isEnglishUi, "स्वीकार करें", "Accept")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    val sent = DeviceLinkManager.respondTaskHandoff(task.fromDeviceId, task.taskId, false, "Declined by user")
                    status = if (sent) deviceUi(isEnglishUi, "Task handoff declined.", "Task handoff declined.") else deviceUi(isEnglishUi, "Task decline response नहीं भेजा जा सका।", "Could not send the task decline response.")
                    incomingTask = null
                }) { Text(deviceUi(isEnglishUi, "अस्वीकार करें", "Decline")) }
            }
        )
    }

    if (showWellbeingShareConfirmation) {
        AlertDialog(
            onDismissRequest = { showWellbeingShareConfirmation = false },
            title = { Text(deviceUi(isEnglishUi, "वेलबीइंग सेटिंग्स साझा करें?", "Share wellbeing settings?")) },
            text = {
                Text(deviceUi(isEnglishUi, "यह एन्क्रिप्टेड लिंक से इस पेयर किए डिवाइस को आपके सेव किए प्राथमिक/वैकल्पिक फोन नंबर और रिमाइंडर का समय भेजेगा। आपकी स्थानीय अनुमति और SIM caller-device चयन साझा नहीं होंगे। दूसरी ओर सेटिंग्स लागू करने से पहले अलग अनुमति माँगी जाएगी।", "This sends your saved primary/alternate phone numbers and reminder time to this paired device over an encrypted link. Your local permissions and SIM caller-device selection are not shared. The receiving device must separately approve applying the settings."))
            },
            confirmButton = {
                TextButton(onClick = {
                    val sent = selectedPeer?.let { DeviceLinkManager.sendWellbeingSettingsProposal(it.id) } == true
                    status = if (sent) deviceUi(isEnglishUi, "Encrypted wellbeing settings proposal भेजा गया; receiver की local approval बाकी है।", "Encrypted wellbeing settings proposal sent; receiver approval is pending.")
                        else deviceUi(isEnglishUi, "Settings proposal नहीं भेजा गया। Primary number, secure pairing और connection जाँचें।", "Settings proposal was not sent. Check the primary number, secure pairing, and connection.")
                    showWellbeingShareConfirmation = false
                }) { Text(deviceUi(isEnglishUi, "सुरक्षित रूप से साझा करें", "Share securely")) }
            },
            dismissButton = {
                TextButton(onClick = { showWellbeingShareConfirmation = false }) { Text(deviceUi(isEnglishUi, "रद्द करें", "Cancel")) }
            }
        )
    }

    WellbeingSettingsProposalHandoff.pendingProposal.value?.let { proposal ->
        AlertDialog(
            onDismissRequest = { WellbeingSettingsProposalHandoff.clear() },
            title = { Text(deviceUi(isEnglishUi, "वेलबीइंग सेटिंग्स की समीक्षा करें", "Review wellbeing settings")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(deviceUi(isEnglishUi, "पेयर किया डिवाइस: ${proposal.sourceDeviceId}", "Paired device: ${proposal.sourceDeviceId}"))
                    Text(deviceUi(isEnglishUi, "प्राथमिक नंबर: ${proposal.primaryNumber}", "Primary number: ${proposal.primaryNumber}"))
                    Text(deviceUi(isEnglishUi, "वैकल्पिक नंबर: ${proposal.alternateNumber.ifBlank { "नहीं दिया गया" }}", "Alternate number: ${proposal.alternateNumber.ifBlank { "Not provided" }}"))
                    Text(deviceUi(isEnglishUi, "निष्क्रियता सीमा: ${proposal.thresholdHours} घंटे", "Inactivity threshold: ${proposal.thresholdHours} hours"))
                    Text("शांत समय: ${proposal.quietStartMinutes / 60}:${(proposal.quietStartMinutes % 60).toString().padStart(2, '0')}–${proposal.quietEndMinutes / 60}:${(proposal.quietEndMinutes % 60).toString().padStart(2, '0')}")
                    Text(deviceUi(isEnglishUi, "स्वीकार करने पर केवल नंबर और समय अपडेट होंगे। इससे फोन की मौजूदा चालू/बंद अनुमति या SIM caller चयन नहीं बदलेगा। कोई कॉल अपने-आप नहीं लगेगी।", "Accepting updates only the numbers and schedule. It does not change this phone’s existing permissions or SIM caller selection. No call will be placed automatically."))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val store = WellbeingCheckInStore(context.applicationContext)
                    val current = store.settings()
                    val accepted = store.configure(
                        enabled = current.enabled,
                        primaryNumber = proposal.primaryNumber,
                        alternateNumber = proposal.alternateNumber,
                        callerDeviceId = current.callerDeviceId,
                        thresholdHours = proposal.thresholdHours,
                        quietStartMinutes = proposal.quietStartMinutes,
                        quietEndMinutes = proposal.quietEndMinutes
                    )
                    status = if (accepted) "Wellbeing settings update saved locally; caller consent unchanged."
                        else "Settings update rejected. Existing local settings were kept."
                    WellbeingSettingsProposalHandoff.clear()
                }) { Text(deviceUi(isEnglishUi, "सेटिंग्स स्वीकार करें", "Accept settings")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    status = "Wellbeing settings proposal declined."
                    WellbeingSettingsProposalHandoff.clear()
                }) { Text(deviceUi(isEnglishUi, "अस्वीकार करें", "Decline")) }
            }
        )
    }

    pendingFingerprint?.let { (peerId, fingerprint) ->
        AlertDialog(
            onDismissRequest = { pendingFingerprint = null },
            title = { Text(deviceUi(isEnglishUi, "पेयर किए डिवाइस का सत्यापन करें", "Verify paired device")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(deviceUi(isEnglishUi, "डिवाइस ID: $peerId", "Device ID: $peerId"))
                    Text(deviceUi(isEnglishUi, "सुरक्षा फ़िंगरप्रिंट:", "Security fingerprint:"), fontWeight = FontWeight.Bold)
                    Text(fingerprint, color = colors.accent)
                    Text(deviceUi(isEnglishUi, "इस फ़िंगरप्रिंट की तुलना किसी विश्वसनीय माध्यम से पेयर किए डिवाइस से करें। पुष्टि तभी करें जब दोनों डिवाइस पर एक जैसा मान दिखाई दे।", "Compare this fingerprint with the paired device using a trusted channel. Confirm only when the value matches on both devices."))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val confirmed = DeviceLinkManager.confirmE2EPeer(peerId, fingerprint)
                    status = if (confirmed) "Local fingerprint confirmed. Waiting for peer confirmation." else "Fingerprint confirmation failed."
                    pendingFingerprint = null
                }) { Text(deviceUi(isEnglishUi, "फ़िंगरप्रिंट की पुष्टि करें", "Confirm fingerprint")) }
            },
            dismissButton = {
                TextButton(onClick = { pendingFingerprint = null }) { Text(deviceUi(isEnglishUi, "अभी नहीं", "Not now")) }
            }
        )
    }


    if (showClearPairing) {
        AlertDialog(
            onDismissRequest = { showClearPairing = false },
            title = { Text(deviceUi(isEnglishUi, "इस फोन की सेव पेयरिंग मिटाएँ?", "Clear this phone’s saved pairing?")) },
            text = { Text(deviceUi(isEnglishUi, "इससे यह फोन डिस्कनेक्ट होगा और इसके स्थानीय एन्क्रिप्टेड क्रेडेंशियल मिट जाएँगे। Relay session से अन्य पेयर किए डिवाइस की अनुमति रद्द नहीं होगी।", "This disconnects this phone and deletes its local encrypted credentials. It does not revoke access for other paired devices in the relay session.")) },
            confirmButton = {
                TextButton(onClick = {
                    DeviceLinkManager.disconnect(context, clearSavedCredentials = true)
                    connected = false
                    peers = emptyList()
                    pairingCode = ""
                    status = "Disconnected and this phone’s saved credentials were cleared."
                    showClearPairing = false
                }) { Text(deviceUi(isEnglishUi, "स्थानीय पेयरिंग मिटाएँ", "Clear local pairing")) }
            },
            dismissButton = { TextButton(onClick = { showClearPairing = false }) { Text(deviceUi(isEnglishUi, "रद्द करें", "Cancel")) } }
        )
    }
}
