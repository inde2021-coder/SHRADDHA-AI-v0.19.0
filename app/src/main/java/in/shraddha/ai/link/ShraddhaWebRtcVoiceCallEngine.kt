package `in`.shraddha.ai.link

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.Lia.assistant.phone.PeerCallForegroundService
import org.json.JSONObject
import livekit.org.webrtc.AudioSource
import livekit.org.webrtc.AudioTrack
import livekit.org.webrtc.DataChannel
import livekit.org.webrtc.IceCandidate
import livekit.org.webrtc.IceCandidateErrorEvent
import livekit.org.webrtc.MediaConstraints
import livekit.org.webrtc.PeerConnection
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.RtpTransceiver
import livekit.org.webrtc.SessionDescription
import livekit.org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Audio-only WebRTC media engine. Signaling is carried by DeviceLinkManager's
 * mutually verified AES-GCM E2E channel; the relay never receives media keys or audio.
 *
 * Callers must request RECORD_AUDIO at runtime and run this engine only while a
 * user-visible call UI/foreground microphone service is active.
 */
class ShraddhaWebRtcVoiceCallEngine(
    context: Context,
    private val onState: (String) -> Unit
) {
    companion object {
        private const val MAX_PENDING_ICE_CANDIDATES = 256
        private val activeEngine = java.util.concurrent.atomic.AtomicReference<ShraddhaWebRtcVoiceCallEngine?>(null)
        private val factoryInitLock = Any()

        /** Privacy emergency-stop hook for the single active paired-device call engine. */
        fun emergencyStop() {
            activeEngine.getAndSet(null)?.dispose()
        }
        private var factoryInitialized = false

        private fun ensureFactoryInitialized(context: Context) {
            synchronized(factoryInitLock) {
                if (!factoryInitialized) {
                    PeerConnectionFactory.initialize(
                        PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions()
                    )
                    factoryInitialized = true
                }
            }
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val closed = AtomicBoolean(false)
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    @Volatile private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    @Volatile private var activePeerId: String? = null
    @Volatile private var activeCallId: String? = null
    @Volatile private var isCaller = false
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var previousSpeakerState = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var muted = false
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private var inviteTimeout: Runnable? = null
    private val pendingIceCandidates = mutableListOf<IceCandidate>()
    @Volatile private var iceRestartAttempts = 0
    private var iceRestartRunnable: Runnable? = null
    private var iceRestartTimeout: Runnable? = null
    private val maxIceRestartAttempts = 2

    init {
        // There is one microphone call engine per app process. Replacing an old
        // screen/session must tear down its media and audio focus before this one starts.
        val previous = activeEngine.getAndSet(this)
        if (previous != null && previous !== this) previous.dispose()
    }

    @Synchronized
    fun startOutgoing(peerId: String): String? {
        if (closed.get() || peerId.isBlank() || !DeviceLinkManager.isE2ETrusted(peerId) ||
            activeCallId != null) return null
        val callId = UUID.randomUUID().toString().replace("-", "")
        activePeerId = peerId
        activeCallId = callId
        isCaller = true
        val sent = DeviceLinkManager.sendVoiceCallSignal(peerId, "voice_call_invite", callId)
        if (!sent) {
            resetSession()
            onState("कॉल आमंत्रण नहीं भेजा जा सका")
            return null
        }
        onState("कॉल लग रही है…")
        val timeout = Runnable {
            if (activeCallId == callId && isCaller && peerConnection == null) {
                finishLocal("कोई जवाब नहीं आया — कॉल समाप्त")
            }
        }
        inviteTimeout = timeout
        timeoutHandler.postDelayed(timeout, 45_000L)
        return callId
    }

    @Synchronized
    fun acceptIncoming(peerId: String, callId: String): Boolean {
        if (closed.get() || peerId.isBlank() ||
            !callId.matches(Regex("[A-Za-z0-9_-]{16,64}")) ||
            !DeviceLinkManager.isE2ETrusted(peerId)) return false

        // onSignal() reserves the incoming call before the UI displays its accept/reject
        // controls. Accept that exact pending invitation instead of rejecting it merely
        // because activeCallId is already populated.
        val reservedCallId = activeCallId
        if (reservedCallId != null) {
            if (activePeerId != peerId || reservedCallId != callId || isCaller || peerConnection != null) {
                return false
            }
        } else {
            activePeerId = peerId
            activeCallId = callId
            isCaller = false
        }
        if (!prepareMedia()) {
            resetSession()
            return false
        }
        inviteTimeout?.let(timeoutHandler::removeCallbacks)
        inviteTimeout = null
        if (!DeviceLinkManager.sendVoiceCallSignal(peerId, "voice_call_accept", callId)) {
            resetSession()
            onState("कॉल स्वीकार नहीं हो सकी")
            return false
        }
        onState("कनेक्ट हो रहा है…")
        return true
    }

    @Synchronized
    fun rejectIncoming(peerId: String, callId: String): Boolean {
        if (!callId.matches(Regex("[A-Za-z0-9_-]{16,64}")) || peerId.isBlank() ||
            activePeerId != peerId || activeCallId != callId || isCaller || peerConnection != null) return false
        val sent = DeviceLinkManager.sendVoiceCallSignal(peerId, "voice_call_reject", callId)
        // Releasing the reserved invite is essential: otherwise the rejected call keeps
        // activeCallId occupied and blocks every subsequent outgoing/incoming call.
        resetSession()
        onState(if (sent) "कॉल अस्वीकार की गई" else "कॉल अस्वीकार नहीं भेजी जा सकी")
        return sent
    }

    /** Route all authenticated call signals received from DeviceLinkManager here. */
    @Synchronized
    fun onSignal(peerId: String, kind: String, payload: JSONObject) {
        if (closed.get()) return
        val callId = payload.optString("_callId")
        val expectedId = activeCallId
        if (kind == "voice_call_invite") {
            if (expectedId != null || !DeviceLinkManager.isE2ETrusted(peerId)) return
            val createdAt = payload.optLong("createdAt", 0L)
            val incomingCallId = payload.optString("callId", callId)
            if (createdAt <= 0L || System.currentTimeMillis() - createdAt !in -60_000L..45_000L ||
                !incomingCallId.matches(Regex("[A-Za-z0-9_-]{16,64}")) || callId != incomingCallId) return
            activePeerId = peerId
            activeCallId = incomingCallId
            isCaller = false
            val incomingTimeout = Runnable {
                if (activeCallId == incomingCallId && !isCaller && peerConnection == null) {
                    finishLocal("मिस्ड कॉल — आमंत्रण समाप्त", notifyPeer = false)
                }
            }
            inviteTimeout = incomingTimeout
            timeoutHandler.postDelayed(incomingTimeout, 45_000L)
            onState("INCOMING_CALL")
            return
        }
        // Correlate every signal to the exact active call, not just the paired peer.
        if (expectedId == null || activePeerId != peerId || callId != expectedId) return
        val currentCallId = expectedId
        when (kind) {
            "voice_call_accept" -> {
                inviteTimeout?.let(timeoutHandler::removeCallbacks)
                inviteTimeout = null
                if (!isCaller || !prepareMedia()) {
                    finishLocal("मीडिया शुरू नहीं हो सका")
                    return
                }
                createOffer(currentCallId)
            }
            "voice_call_reject" -> finishLocal("कॉल अस्वीकार की गई", notifyPeer = false)
            "voice_call_busy" -> finishLocal("दूसरा फोन व्यस्त है", notifyPeer = false)
            "voice_call_offer" -> {
                if (isCaller || peerConnection == null) return
                val sdp = payload.optString("sdp")
                if (sdp.isBlank() || sdp.length > 80_000) {
                    finishLocal("अमान्य कॉल प्रस्ताव")
                    return
                }
                val description = SessionDescription(SessionDescription.Type.OFFER, sdp)
                peerConnection?.setRemoteDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        if (!isCurrentCall(peerId, currentCallId)) return
                        flushPendingIceCandidates()
                        createAnswer(currentCallId)
                    }
                    override fun onSetFailure(error: String) {
                        if (isCurrentCall(peerId, currentCallId)) finishLocal("कॉल कनेक्ट नहीं हुई")
                    }
                }, description)
            }
            "voice_call_answer" -> {
                if (!isCaller) return
                val sdp = payload.optString("sdp")
                if (sdp.isBlank() || sdp.length > 80_000) {
                    finishLocal("अमान्य कॉल उत्तर")
                    return
                }
                peerConnection?.setRemoteDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        if (!isCurrentCall(peerId, currentCallId)) return
                        flushPendingIceCandidates()
                        onState("CONNECTED")
                    }
                    override fun onSetFailure(error: String) {
                        if (isCurrentCall(peerId, currentCallId)) finishLocal("कॉल कनेक्ट नहीं हुई")
                    }
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "voice_call_ice" -> {
                val candidate = payload.optString("candidate")
                val mid = payload.optString("sdpMid").takeIf { it.isNotBlank() }
                val line = payload.optString("sdpMLineIndex").toIntOrNull() ?: return
                if (candidate.isNotBlank() && candidate.length <= 4096 && line in 0..65535) {
                    val parsed = IceCandidate(mid, line, candidate)
                    if (peerConnection?.remoteDescription != null) {
                        peerConnection?.addIceCandidate(parsed)
                    } else {
                        if (pendingIceCandidates.size >= MAX_PENDING_ICE_CANDIDATES) {
                            finishLocal("कॉल नेटवर्क संदेश सीमा पार कर गई")
                            return
                        }
                        if (pendingIceCandidates.none { it.sdp == parsed.sdp && it.sdpMid == parsed.sdpMid &&
                                it.sdpMLineIndex == parsed.sdpMLineIndex }) {
                            pendingIceCandidates.add(parsed)
                        }
                    }
                }
            }
            "voice_call_end" -> finishLocal("कॉल समाप्त", notifyPeer = false)
        }
    }

    @Synchronized
    fun setMuted(value: Boolean) {
        muted = value
        audioTrack?.setEnabled(!value)
    }

    @Synchronized
    fun setSpeakerEnabled(enabled: Boolean) {
        audioManager.isSpeakerphoneOn = enabled
    }

    @Synchronized
    fun endCall() {
        val peer = activePeerId
        val call = activeCallId
        if (peer != null && call != null) {
            DeviceLinkManager.sendVoiceCallSignal(peer, "voice_call_end", call)
        }
        finishLocal("कॉल समाप्त", notifyPeer = false)
    }

    @Synchronized
    fun dispose() {
        val peer = activePeerId
        val call = activeCallId
        if (peer != null && call != null) {
            DeviceLinkManager.sendVoiceCallSignal(peer, "voice_call_end", call)
        }
        if (!closed.compareAndSet(false, true)) return
        activeEngine.compareAndSet(this, null)
        resetSession()
        runCatching { peerConnectionFactory?.dispose() }
        peerConnectionFactory = null
        runCatching { audioDeviceModule?.release() }
        audioDeviceModule = null
    }

    private fun prepareMedia(): Boolean = runCatching {
        if (appContext.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Microphone permission is required")
        }
        if (peerConnectionFactory == null) {
            ensureFactoryInitialized(appContext)
            val adm = JavaAudioDeviceModule.builder(appContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            audioDeviceModule = adm
            peerConnectionFactory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .createPeerConnectionFactory()
        }
        PeerCallForegroundService.start(appContext)
        previousAudioMode = audioManager.mode
        previousSpeakerState = audioManager.isSpeakerphoneOn
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = true
        val focusResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { }
                .build()
            val result = audioManager.requestAudioFocus(request)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) audioFocusRequest = request
            result
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
        }
        check(focusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            "Audio focus is unavailable; ending the call setup to avoid competing with another active audio session."
        }
        val iceServers = DeviceLinkManager.currentIceServers().flatMap { config ->
            config.urls.map { url ->
                PeerConnection.IceServer.builder(url)
                    .setUsername(config.username.orEmpty())
                    .setPassword(config.credential.orEmpty())
                    .createIceServer()
            }
        }.ifEmpty {
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        }
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }
        val callPeerId = activePeerId ?: throw IllegalStateException("Call peer is unavailable")
        val callId = activeCallId ?: throw IllegalStateException("Call identifier is unavailable")
        peerConnection = peerConnectionFactory?.createPeerConnection(config, observer(callPeerId, callId))
            ?: throw IllegalStateException("Could not create WebRTC peer connection")
        val constraints = MediaConstraints()
        val source = peerConnectionFactory?.createAudioSource(constraints)
            ?: throw IllegalStateException("Could not create microphone source")
        audioSource = source
        val track = peerConnectionFactory?.createAudioTrack("shraddha-audio", source)
            ?: throw IllegalStateException("Could not create microphone track")
        audioTrack = track
        track.setEnabled(!muted)
        peerConnection?.addTrack(track, listOf("shraddha-audio"))
        true
    }.onFailure { onState(it.localizedMessage ?: "कॉल मीडिया शुरू नहीं हो सका") }.getOrDefault(false)

    private fun isCurrentCall(peerId: String, callId: String): Boolean =
        !closed.get() && activePeerId == peerId && activeCallId == callId

    private fun observer(expectedPeerId: String, expectedCallId: String) = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            if (!isCurrentCall(expectedPeerId, expectedCallId)) return
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> {
                    iceRestartAttempts = 0
                    cancelIceRestartTimers()
                    onState("CONNECTED")
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    onState("RECONNECTING")
                    if (isCaller) scheduleIceRestart(0L)
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    onState("RECONNECTING")
                    if (isCaller) scheduleIceRestart(1_500L)
                }
                else -> Unit
            }
        }
        override fun onStandardizedIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            if (!isCurrentCall(expectedPeerId, expectedCallId)) return
            if (state == PeerConnection.PeerConnectionState.FAILED && isCaller) scheduleIceRestart(0L)
            if (state == PeerConnection.PeerConnectionState.CONNECTED) {
                iceRestartAttempts = 0
                cancelIceRestartTimers()
                onState("CONNECTED")
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidate(candidate: IceCandidate) {
            if (!isCurrentCall(expectedPeerId, expectedCallId)) return
            DeviceLinkManager.sendVoiceCallSignal(
                expectedPeerId, "voice_call_ice", expectedCallId,
                JSONObject()
                    .put("candidate", candidate.sdp)
                    .put("sdpMid", candidate.sdpMid ?: "")
                    .put("sdpMLineIndex", candidate.sdpMLineIndex.toString())
            )
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onIceCandidateError(event: IceCandidateErrorEvent) = Unit
        override fun onAddStream(stream: livekit.org.webrtc.MediaStream) = Unit
        override fun onRemoveStream(stream: livekit.org.webrtc.MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out livekit.org.webrtc.MediaStream>) = Unit
        override fun onTrack(transceiver: RtpTransceiver) = Unit
    }

    @Synchronized
    private fun flushPendingIceCandidates() {
        val pc = peerConnection ?: return
        pendingIceCandidates.toList().forEach { pc.addIceCandidate(it) }
        pendingIceCandidates.clear()
    }

    @Synchronized
    private fun scheduleIceRestart(delayMs: Long) {
        if (!isCaller || activeCallId == null || closed.get() || iceRestartRunnable != null || iceRestartTimeout != null) return
        val callId = activeCallId ?: return
        val retry = Runnable {
            iceRestartRunnable = null
            if (activeCallId != callId || !isCaller || closed.get()) return@Runnable
            if (iceRestartAttempts >= maxIceRestartAttempts) {
                finishLocal("नेटवर्क वापस नहीं आया — कॉल सुरक्षित रूप से समाप्त")
                return@Runnable
            }
            iceRestartAttempts += 1
            createOffer(callId, iceRestart = true)
            val timeout = Runnable {
                iceRestartTimeout = null
                if (activeCallId == callId && isCaller &&
                    peerConnection?.iceConnectionState() !in setOf(
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED
                    )) {
                    scheduleIceRestart(0L)
                }
            }
            iceRestartTimeout = timeout
            timeoutHandler.postDelayed(timeout, 12_000L)
        }
        iceRestartRunnable = retry
        timeoutHandler.postDelayed(retry, delayMs)
    }

    @Synchronized
    private fun cancelIceRestartTimers() {
        iceRestartRunnable?.let(timeoutHandler::removeCallbacks)
        iceRestartTimeout?.let(timeoutHandler::removeCallbacks)
        iceRestartRunnable = null
        iceRestartTimeout = null
    }

    private fun createOffer(callId: String, iceRestart: Boolean = false) {
        val pc = peerConnection ?: return
        val peerId = activePeerId ?: return
        if (!isCurrentCall(peerId, callId)) return
        val constraints = MediaConstraints().apply {
            if (iceRestart) mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        pc.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(description: SessionDescription) {
                if (!isCurrentCall(peerId, callId) || peerConnection !== pc) return
                pc.setLocalDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        if (!isCurrentCall(peerId, callId) || peerConnection !== pc) return
                        if (!DeviceLinkManager.sendVoiceCallSignal(
                                peerId, "voice_call_offer", callId,
                                JSONObject().put("sdp", description.description)
                            )
                        ) {
                            if (isCurrentCall(peerId, callId) && peerConnection === pc) {
                                finishLocal("कॉल प्रस्ताव नहीं भेजा जा सका")
                            }
                        }
                    }
                    override fun onSetFailure(error: String) {
                        if (isCurrentCall(peerId, callId) && peerConnection === pc) finishLocal("कॉल प्रस्ताव सेट नहीं हुआ")
                    }
                }, description)
            }
            override fun onCreateFailure(error: String) {
                if (isCurrentCall(peerId, callId) && peerConnection === pc) finishLocal("कॉल प्रस्ताव नहीं बन सका")
            }
        }, constraints)
    }

    private fun createAnswer(callId: String) {
        val pc = peerConnection ?: return
        val peerId = activePeerId ?: return
        if (!isCurrentCall(peerId, callId)) return
        pc.createAnswer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(description: SessionDescription) {
                if (!isCurrentCall(peerId, callId) || peerConnection !== pc) return
                pc.setLocalDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        if (!isCurrentCall(peerId, callId) || peerConnection !== pc) return
                        if (!DeviceLinkManager.sendVoiceCallSignal(
                                peerId, "voice_call_answer", callId,
                                JSONObject().put("sdp", description.description)
                            )
                        ) {
                            if (isCurrentCall(peerId, callId) && peerConnection === pc) {
                                finishLocal("कॉल उत्तर नहीं भेजा जा सका")
                            }
                        }
                    }
                    override fun onSetFailure(error: String) {
                        if (isCurrentCall(peerId, callId) && peerConnection === pc) finishLocal("कॉल उत्तर सेट नहीं हुआ")
                    }
                }, description)
            }
            override fun onCreateFailure(error: String) {
                if (isCurrentCall(peerId, callId) && peerConnection === pc) finishLocal("कॉल उत्तर नहीं बन सका")
            }
        }, MediaConstraints())
    }

    @Synchronized
    private fun finishLocal(message: String, notifyPeer: Boolean = true) {
        val peer = activePeerId
        val call = activeCallId
        if (notifyPeer && peer != null && call != null) {
            DeviceLinkManager.sendVoiceCallSignal(peer, "voice_call_end", call)
        }
        resetSession()
        onState(message)
    }

    @Synchronized
    private fun resetSession() {
        cancelIceRestartTimers()
        iceRestartAttempts = 0
        inviteTimeout?.let(timeoutHandler::removeCallbacks)
        inviteTimeout = null
        pendingIceCandidates.clear()
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        audioManager.mode = previousAudioMode
        audioManager.isSpeakerphoneOn = previousSpeakerState
        PeerCallForegroundService.stop(appContext)
        activePeerId = null
        activeCallId = null
        isCaller = false
        muted = false
    }

    private open class SdpObserverAdapter : livekit.org.webrtc.SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = Unit
        override fun onSetFailure(error: String) = Unit
    }
}
