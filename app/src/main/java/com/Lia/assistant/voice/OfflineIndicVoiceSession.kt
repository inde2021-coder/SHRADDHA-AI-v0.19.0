package com.Lia.assistant.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import `in`.shraddha.ai.brain.LocalOfflineLlm
import `in`.shraddha.ai.brain.LocalBrainCoordinator
import `in`.shraddha.ai.brain.OfflineFirstRoutingPolicy
import `in`.shraddha.ai.brain.PersistentChatMemory
import `in`.shraddha.ai.brain.OfflineCommandEngine
import `in`.shraddha.ai.operator.OfflineUniversalCommandParser
import `in`.shraddha.ai.operator.OperatorActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Local-only Indic microphone pipeline; no network client or cloud fallback exists here. */
class OfflineIndicVoiceSession(
    private val onStatus: (String) -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onBrainResponse: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val MODEL_PREFS = "shraddha_offline_model"
        private const val MODEL_PATH_KEY = "active_model_path"
        private const val MAX_QUEUED_SEGMENTS = 2
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val decoding = AtomicBoolean(false)
    private val sessionEpoch = AtomicLong(0)
    private val segmentLock = Any()

    // AudioRecord callbacks and decodeSegment run off the main thread. All UI-facing
    // callbacks are marshalled to the Android main looper to keep Compose/ViewModel
    // state updates thread-safe.
    private fun emitStatus(message: String) = mainHandler.post { onStatus(message) }
    private fun emitTranscript(text: String) = mainHandler.post { onTranscript(text) }
    private fun emitBrainResponse(text: String) = mainHandler.post { onBrainResponse(text) }
    private fun emitError(message: String) = mainHandler.post { onError(message) }
    private val pendingSegments = ArrayDeque<FloatArray>()
    private val segmenter = OfflineSpeechSegmenter()
    private val commandRepeatGate = OfflineCommandRepeatGate()
    private var selectedLanguage = IndicConformerRuntime.Language.HINDI
    private var appContext: Context? = null
    private var audio: LiveAudioIO? = null

    @Synchronized
    fun start(context: Context, language: IndicConformerRuntime.Language) {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required for offline voice."
        }
        if (!running.compareAndSet(false, true)) return
        val epoch = sessionEpoch.incrementAndGet()
        appContext = context.applicationContext
        selectedLanguage = language
        commandRepeatGate.reset()
        val status = IndicConformerRuntime.status(context, language)
        if (status.availability != IndicConformerRuntime.Availability.READY) {
            running.set(false)
            emitError(status.detail)
            return
        }
        audio = LiveAudioIO(
            onMicChunk = { bytes -> acceptPcm16(bytes, epoch) },
            onMicAmplitude = { },
            onRecordingError = { message ->
                stop()
                emitError(message)
            }
        )
        emitStatus("Offline ${selectedLanguage.label} ready • microphone stays on-device")
        runCatching { audio?.startRecording() }.onFailure {
            stop()
            emitError(it.localizedMessage ?: "Offline microphone could not start.")
        }
    }

    private fun acceptPcm16(bytes: ByteArray, epoch: Long) {
        if (!running.get() || sessionEpoch.get() != epoch || bytes.size < 2) return
        val completed = segmenter.accept(bytes, LiveAudioIO.calculateRms(bytes)) ?: return
        var dropped = false
        val startNow = synchronized(segmentLock) {
            when {
                !running.get() || sessionEpoch.get() != epoch -> {
                    completed.fill(0f)
                    false
                }
                decoding.compareAndSet(false, true) -> true
                pendingSegments.size < MAX_QUEUED_SEGMENTS -> {
                    pendingSegments.addLast(completed)
                    false
                }
                else -> {
                    completed.fill(0f)
                    dropped = true
                    false
                }
            }
        }
        if (startNow) decodeSegment(completed, epoch, selectedLanguage)
        else if (dropped) emitStatus("Offline decoder busy • queue full; this utterance was discarded. Please pause briefly and repeat.")
    }

    private fun decodeSegment(pcm: FloatArray, epoch: Long, language: IndicConformerRuntime.Language) {
        val context = appContext ?: run {
            pcm.fill(0f)
            synchronized(segmentLock) { if (sessionEpoch.get() == epoch) decoding.set(false) }
            return
        }
        scope.launch {
            try {
                if (!running.get() || sessionEpoch.get() != epoch) return@launch
                val transcript = IndicConformerRuntime.transcribe(context, language, pcm).trim()
                if (!running.get() || sessionEpoch.get() != epoch) return@launch
                if (transcript.isBlank()) {
                    emitStatus("No speech recognized • keep speaking")
                    return@launch
                }
                emitTranscript(transcript)
                PersistentChatMemory.record(context, "User", transcript)
                // Resolve deterministic Hindi/Sanskrit/English intents before invoking the
                // local LLM. This produces a proposal only; privileged actions still require
                // the existing confirmation/operator flow and are never executed here.
                val commandProposal = OfflineCommandEngine.recognize(transcript)
                val operatorCommand = OfflineUniversalCommandParser.parse(transcript)
                if (commandProposal != null || operatorCommand.step != null) {
                    if (commandRepeatGate.shouldSuppress(transcript)) {
                        emitStatus("यह command अभी-अभी पहचानी गई थी; duplicate review रोका गया है। Microphone चालू है।")
                        return@launch
                    }
                    val recognizedSummary = commandProposal?.summary ?: operatorCommand.message
                    val proposalText = "ऑफलाइन कमांड पहचानी गई: $recognizedSummary. इसे चलाने से पहले स्पष्ट अनुमति और पुष्टि आवश्यक है।"
                    PersistentChatMemory.record(context, "Assistant", proposalText)
                    emitBrainResponse(proposalText)
                    MobileSpeechOutput.speak(context, proposalText, language.name) { speechResult ->
                        if (running.get() && sessionEpoch.get() == epoch) {
                            emitStatus(speechResult.fold(
                                { "Offline command recognized • Shraddha replied aloud" },
                                { "Offline command recognized, but speech output failed: ${it.localizedMessage ?: "offline voice unavailable"}" }
                            ))
                        }
                    }
                    // Hand deterministic, locally supported commands to the compact
                    // operator review screen. Nothing runs automatically: the user must
                    // inspect the transcript and tap the command button.
                    if (operatorCommand.step != null) {
                        runCatching {
                            context.startActivity(Intent(context, OperatorActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra("mobile_voice_command", transcript)
                            })
                        }.onSuccess {
                            emitStatus("Offline command ready • review it and tap कमांड चलाएँ to confirm")
                        }.onFailure {
                            emitStatus("Offline command recognized • open Operator to review and confirm")
                        }
                    } else {
                        emitStatus("Offline command recognized • this action needs its dedicated safe confirmation flow")
                    }
                    // Keep the offline microphone session active. A short exact-transcript
                    // cooldown above prevents repeated segment proposals without restarting audio.
                    return@launch
                }
                val modelPath = context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE)
                    .getString(MODEL_PATH_KEY, "").orEmpty()
                if (modelPath.isBlank() || !File(modelPath).isFile) {
                    val notice = when (language) {
                        IndicConformerRuntime.Language.MARATHI ->
                            "तुमचे बोलणे मला ऐकू आले. माझे ऑफलाइन AI मॉडेल अजून स्थापित झालेले नाही. कृपया सेटिंग्जमधून मॉडेल स्थापित करा."
                        IndicConformerRuntime.Language.SANSKRIT ->
                            "भवतः वचनं मया श्रुतम्। मम स्थानीयं कृत्रिमबुद्धिमत्तामॉडेल अद्यापि स्थापितं नास्ति। कृपया तत् संस्थापयतु।"
                        else ->
                            "आपकी बात मुझे सुनाई दी। मेरा Offline AI model अभी install नहीं है। कृपया Settings में जाकर Offline AI model install करें, फिर मैं पूरा जवाब दे पाऊँगी।"
                    }
                    emitBrainResponse(notice)
                    MobileSpeechOutput.speak(context, notice, language.name) { speechResult ->
                        if (running.get() && sessionEpoch.get() == epoch) {
                            emitStatus(speechResult.fold(
                                { "Speech recognized • setup guidance spoken aloud" },
                                { "Speech recognized, but offline voice is unavailable: ${it.localizedMessage ?: "install this language's offline voice"}" }
                            ))
                        }
                    }
                    return@launch
                }
                val brainOutcome = LocalBrainCoordinator.answer(
                    OfflineFirstRoutingPolicy.TaskKind.GENERAL_CHAT,
                    OfflineFirstRoutingPolicy.Availability(
                        deterministicSkillAvailable = false,
                        localModelAvailable = true,
                        localKnowledgeAvailable = false,
                        networkAvailable = false,
                        freeApiEnabledByUser = false,
                        freeQuotaAvailable = false
                    ),
                    LocalBrainCoordinator.Engines(localModel = {
                        LocalOfflineLlm.generate(
                            context,
                            modelPath,
                            "User voice transcript (" + language.label + "): $transcript\nRespond naturally in the same language. This is local-only; do not claim device actions."
                        )
                    })
                )
                if (!running.get() || sessionEpoch.get() != epoch) return@launch
                if (!brainOutcome.successful || brainOutcome.usedCloud) {
                    val fallbackText = brainOutcome.text.ifBlank {
                        "माफ़ कीजिए, मेरा Offline AI model अभी जवाब तैयार नहीं कर पाया। कृपया दोबारा बोलें।"
                    }
                    emitBrainResponse(fallbackText)
                    MobileSpeechOutput.speak(context, fallbackText, language.name) { speechResult ->
                        if (running.get() && sessionEpoch.get() == epoch) {
                            emitStatus(speechResult.fold(
                                { "Offline Brain unavailable • fallback reply spoken aloud" },
                                { "Offline Brain unavailable • speech output failed: ${it.localizedMessage ?: "offline voice unavailable"}" }
                            ))
                        }
                    }
                    if (brainOutcome.failure != null) emitStatus("Offline Brain did not complete: " + brainOutcome.failure)
                    return@launch
                }
                val answer = brainOutcome.text
                PersistentChatMemory.record(context, "Assistant", answer)
                emitBrainResponse(answer)
                // Recognition, reasoning and speech stay on the phone. Prefer the
                // verified app-private Piper pack; otherwise use only an installed
                // Android voice that explicitly does not require network synthesis.
                val latinLetters = answer.count { it in 'A'..'Z' || it in 'a'..'z' }
                val detectedVoiceLanguage = when {
                    latinLetters > answer.count { it in '\u0900'..'\u097F' } -> "ENGLISH"
                    language == IndicConformerRuntime.Language.MARATHI -> "MARATHI"
                    language == IndicConformerRuntime.Language.SANSKRIT -> "SANSKRIT"
                    else -> "HINDI"
                }
                emitStatus("Offline " + language.label + " • speaking on this phone")
                MobileSpeechOutput.speak(context, answer, detectedVoiceLanguage) { speechResult ->
                    if (running.get() && sessionEpoch.get() == epoch) {
                        emitStatus(
                            speechResult.fold(
                                { "Offline " + language.label + " • Brain response spoken" },
                                { "Offline text response ready; install this language's offline voice library: " +
                                    (it.localizedMessage ?: "voice unavailable") }
                            )
                        )
                    }
                }
            } catch (error: Exception) {
                // A decoder/LLM failure must not leave the microphone recording indefinitely.
                // Stop first to invalidate queued segments and release AudioRecord, then surface it.
                stop()
                emitError(error.localizedMessage ?: "Offline speech processing failed.")
            } finally {
                pcm.fill(0f)
                val next = synchronized(segmentLock) {
                    if (!running.get() || sessionEpoch.get() != epoch) {
                        if (sessionEpoch.get() == epoch) {
                            while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
                            decoding.set(false)
                        }
                        null
                    } else {
                        val queued = if (pendingSegments.isEmpty()) null else pendingSegments.removeFirst()
                        if (queued == null) decoding.set(false)
                        queued
                    }
                }
                if (next != null) decodeSegment(next, epoch, language)
            }
        }
    }

    @Synchronized
    fun stop() {
        commandRepeatGate.reset()
        if (!running.getAndSet(false)) return
        sessionEpoch.incrementAndGet()
        synchronized(segmentLock) {
            while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
            decoding.set(false)
        }
        runCatching { audio?.release() }
        audio = null
        // Stopping the microphone/session must also stop any in-progress local TTS playback.
        OfflineShraddhaVoiceRuntime.stop()
        segmenter.reset()
        emitStatus("Offline microphone stopped")
    }

    @Synchronized
    fun release() {
        stop()
        scope.cancel()
        appContext = null
    }
}
