package com.Lia.assistant.ui.screens.phone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.link.ShraddhaWebRtcVoiceCallEngine
import org.json.JSONObject

@Composable
fun PairedPhoneVoiceCallCard() {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var devices by remember { mutableStateOf(DeviceLinkManager.pairedDevices()) }
    var incoming by remember { mutableStateOf<Pair<String, String>?>(null) }
    var status by remember { mutableStateOf("अपने दूसरे paired फोन से मुफ्त इंटरनेट कॉल करें।") }
    var active by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf(true) }
    var pendingStartPeer by remember { mutableStateOf<String?>(null) }
    var pendingAccept by remember { mutableStateOf<Pair<String, String>?>(null) }
    var incomingTimeout by remember { mutableStateOf<Runnable?>(null) }
    var microphoneGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    val engine = remember {
        ShraddhaWebRtcVoiceCallEngine(context) { newStatus ->
            mainHandler.post {
                status = when (newStatus) {
                    "CONNECTED" -> "कॉल जुड़ गई — अब बात कर सकते हैं"
                    "RECONNECTING" -> "नेटवर्क फिर से जोड़ा जा रहा है…"
                    "ICE_FAILED", "CONNECTION_FAILED" -> "नेटवर्क कनेक्शन विफल — कॉल समाप्त करें और फिर प्रयास करें"
                    else -> newStatus
                }
                if (newStatus in setOf("कॉल समाप्त", "कॉल अस्वीकार की गई", "दूसरा फोन व्यस्त है", "मीडिया शुरू नहीं हो सका", "कॉल आमंत्रण नहीं भेजा जा सका", "कॉल कनेक्ट नहीं हुई")) {
                    active = false
                    connected = false
                    muted = false
                }
                if (newStatus == "CONNECTED") {
                    active = true
                    connected = true
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneGranted = granted
        if (granted) {
            pendingStartPeer?.let { peer ->
                active = engine.startOutgoing(peer) != null
                pendingStartPeer = null
            }
            pendingAccept?.let { (peer, callId) ->
                active = engine.acceptIncoming(peer, callId)
                pendingAccept = null
            }
        } else {
            pendingStartPeer = null
            pendingAccept = null
            status = "कॉल के लिए माइक्रोफोन अनुमति आवश्यक है।"
        }
    }

    DisposableEffect(engine) {
        DeviceLinkManager.onVoiceCallSignal = { peerId, kind, payload ->
            mainHandler.post {
                val callId = payload.optString("_callId")
                if (kind == "voice_call_invite") {
                    if (active || incoming != null) {
                        DeviceLinkManager.sendVoiceCallSignal(peerId, "voice_call_busy", callId)
                    } else {
                        incomingTimeout?.let(mainHandler::removeCallbacks)
                        incoming = peerId to callId
                        status = if (microphoneGranted) "दूसरे फोन से इनकमिंग कॉल" else "इनकमिंग कॉल — स्वीकार करने के लिए माइक्रोफोन अनुमति दें"
                        val timeout = Runnable {
                            if (incoming?.second == callId) {
                                engine.rejectIncoming(peerId, callId)
                                incoming = null
                                status = "मिस्ड कॉल"
                            }
                        }
                        incomingTimeout = timeout
                        mainHandler.postDelayed(timeout, 40_000L)
                    }
                } else {
                    engine.onSignal(peerId, kind, payload)
                }
            }
        }
        onDispose {
            if (DeviceLinkManager.onVoiceCallSignal != null) DeviceLinkManager.onVoiceCallSignal = null
            incomingTimeout?.let(mainHandler::removeCallbacks)
            engine.dispose()
        }
    }

    NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("FREE PAIRED-PHONE CALLING", color = colors.textPrimary, fontSize = 14.sp)
            Text(
                "यह इंटरनेट से फोन-से-फोन आवाज़ कॉल है — SIM कॉल नहीं। दोनों फोन में Shraddha AI और सुरक्षित pairing जरूरी है। कोई paid telephony provider नहीं।",
                color = colors.textSecondary,
                fontSize = 12.sp
            )
            Text(status, color = colors.accent, fontSize = 13.sp)
            NovaButton(
                text = "Refresh paired phones",
                onClick = { devices = DeviceLinkManager.pairedDevices() },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.TEXT
            )
            if (incoming != null) {
                val call = incoming!!
                val peerName = devices.firstOrNull { it.id == call.first }?.name ?: "Paired phone"
                Text("$peerName से कॉल आ रही है", color = colors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(
                        text = "Accept",
                        onClick = {
                            incomingTimeout?.let(mainHandler::removeCallbacks)
                            incomingTimeout = null
                            if (microphoneGranted) {
                                active = engine.acceptIncoming(call.first, call.second)
                            } else {
                                pendingAccept = call
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                            incoming = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    NovaButton(
                        text = "Reject",
                        onClick = {
                            incomingTimeout?.let(mainHandler::removeCallbacks)
                            incomingTimeout = null
                            engine.rejectIncoming(call.first, call.second)
                            incoming = null
                            status = "कॉल अस्वीकार की गई"
                        },
                        modifier = Modifier.weight(1f),
                        type = NovaButtonType.SECONDARY
                    )
                }
            }
            if (active) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(
                        text = if (muted) "Unmute" else "Mute",
                        onClick = { muted = !muted; engine.setMuted(muted) },
                        modifier = Modifier.weight(1f),
                        type = NovaButtonType.SECONDARY
                    )
                    NovaButton(
                        text = if (speaker) "Speaker on" else "Speaker off",
                        onClick = { speaker = !speaker; engine.setSpeakerEnabled(speaker) },
                        modifier = Modifier.weight(1f),
                        type = NovaButtonType.SECONDARY
                    )
                }
                NovaButton(
                    text = "End call",
                    onClick = { engine.endCall(); active = false; connected = false },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            } else {
                val callable = devices.filter { it.online && DeviceLinkManager.isE2ETrusted(it.id) }
                if (callable.isEmpty()) {
                    Text("अभी कोई mutually verified paired phone online नहीं है। दोनों फोन पर Shraddha खोलें और pairing online रखें।", color = colors.textSecondary, fontSize = 12.sp)
                }
                callable.forEach { device ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(device.name, color = colors.textPrimary, fontSize = 13.sp)
                            Text("Secure · Online", color = colors.textSecondary, fontSize = 10.sp)
                        }
                        NovaButton(
                            text = "Call",
                            onClick = {
                                if (microphoneGranted) {
                                    active = engine.startOutgoing(device.id) != null
                                } else {
                                    pendingStartPeer = device.id
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = !active && incoming == null
                        )
                    }
                }
            }
            Text(
                "अभी दोनों फोन में Shraddha का Phone Call Agent / Call Center स्क्रीन खुला और paired connection online रहना चाहिए। ऐप बंद, force-stop या फोन offline होने पर incoming ring अभी उपलब्ध नहीं है।",
                color = colors.textSecondary,
                fontSize = 11.sp
            )
            Text(
                "नेटवर्क: उपलब्ध होने पर सुरक्षित server-configured TURN relay इस्तेमाल होगा; अन्यथा direct STUN/P2P connection बनेगा। Direct mode में दूसरे फोन को आपका public network IP दिख सकता है। TURN hosting और bandwidth पर खर्च हो सकता है।",
                color = colors.textSecondary,
                fontSize = 11.sp
            )
        }
    }
}
