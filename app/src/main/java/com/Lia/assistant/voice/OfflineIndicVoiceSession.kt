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
    @Volatile private var muted = false
    private val sessionEpoch = AtomicLong(0)
    private val segmentLock = Any()

    // AudioRecord callbacks and decodeSegment run off the main thread. All UI-facing
    // callbacks are marshalled to the Android main looper to keep Compose/ViewModel
    // state updates thread-safe.
    private fun dispatchUiCallback(expectedEpoch: Long, label: String, callback: () -> Unit) {
        // Use the producer epoch; reading the current epoch here can bless stale work.
        mainHandler.post {
            if (!VoiceSessionEpochPolicy.isCurrentCallback(expectedEpoch, sessionEpoch.get())) return@post
            runCatching(callback).onFailure { error ->
                android.util.Log.e("OfflineIndicVoiceSession", "UI callback failed: $label", error)
            }
        }
    }

    private fun emitStatus(message: String, expectedEpoch: Long = sessionEpoch.get()) =
        dispatchUiCallback(expectedEpoch, "status") { onStatus(message) }
    private fun emitTranscript(text: String, expectedEpoch: Long) =
        dispatchUiCallback(expectedEpoch, "transcript") { onTranscript(text) }
    private fun emitBrainResponse(text: String, expectedEpoch: Long) =
        dispatchUiCallback(expectedEpoch, "brain response") { onBrainResponse(text) }
    private fun emitError(message: String, expectedEpoch: Long = sessionEpoch.get()) =
        dispatchUiCallback(expectedEpoch, "error") { onError(message) }

    // Use the repository's verified, user-installed on-device voice pack. Do not
    // reference an unavailable speech helper or silently route offline speech to cloud.
    private fun speakLocally(
        context: Context,
        text: String,
        language: OfflineShraddhaVoiceRuntime.Language,
        epoch: Long,
        successMessage: String,
        failureMessage: String
    ) {
        if (!running.get() || sessionEpoch.get() != epoch) return
        emitStatus("Speaking with local Shraddha voice • ${language.name.lowercase()}", epoch)
        val result = OfflineShraddhaVoiceRuntime.speak(context, text, language) {
            running.get() && sessionEpoch.get() == epoch
        }
        if (running.get() && sessionEpoch.get() == epoch) {
            emitStatus(result.fold({ successMessage }, {
                failureMessage + ": " + (it.localizedMessage ?: "local voice pack unavailable")
            }))
        }
    }
    private val pendingSegments = ArrayDeque<FloatArray>()
    private val segmenter = OfflineSpeechSegmenter()
    private val commandRepeatGate = OfflineCommandRepeatGate()
    private var selectedLanguage = IndicConformerRuntime.Language.HINDI
    private var appContext: Context? = null
    private var audio: LiveAudioIO? = null

    @Synchronized
    fun start(
        context: Context,
        language: IndicConformerRuntime.Language,
        verifiedStatus: IndicConformerRuntime.Status? = null
    ) {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required for offline voice."
        }
        if (!running.compareAndSet(false, true)) return
        val epoch = sessionEpoch.incrementAndGet()
        muted = false
        appContext = context.applicationContext
        selectedLanguage = language
        commandRepeatGate.reset()
        val status = verifiedStatus?.takeIf { it.language == language }
            ?: IndicConformerRuntime.status(context, language)
        if (status.availability != IndicConformerRuntime.Availability.READY) {
            running.set(false)
            emitError(status.detail, epoch)
            return
        }
        audio = LiveAudioIO(
            onMicChunk = { bytes -> acceptPcm16(bytes, epoch) },
            onMicAmplitude = { },
            onRecordingError = { message ->
                // Ignore late failures from a microphone instance superseded by a newer start.
                if (sessionEpoch.get() == epoch) {
                    stop()
                    emitError(message)
                }
            }
        )
        emitStatus("Offline ${selectedLanguage.label} ready • microphone stays on-device", epoch)
        runCatching { audio?.startRecording() }.onFailure {
            stop()
            emitError(it.localizedMessage ?: "Offline microphone could not start.")
        }
    }

    private fun acceptPcm16(bytes: ByteArray, epoch: Long) {
        var completed: FloatArray? = null
        var startNow = false
        var dropped = false
        synchronized(segmentLock) {
            if (!running.get() || sessionEpoch.get() != epoch || muted || bytes.size < 2) return
            completed = segmenter.accept(bytes, LiveAudioIO.calculateRms(bytes)) ?: return
            val segment = completed ?: return
            when {
                !running.get() || sessionEpoch.get() != epoch || muted -> {
                    segment.fill(0f)
                    completed = null
                }
                decoding.compareAndSet(false, true) -> startNow = true
                pendingSegments.size < MAX_QUEUED_SEGMENTS -> pendingSegments.addLast(segment)
                else -> {
                    segment.fill(0f)
                    completed = null
                    dropped = true
                }
            }
        }
        val segment = completed
        if (segment != null && startNow) decodeSegment(segment, epoch, selectedLanguage)
        if (dropped) emitStatus("Offline decoder busy • queue full; this utterance was discarded. Please pause briefly and repeat.", epoch)
    }

    /** Prevent muted microphone frames and buffered speech from reaching offline recognition. */
    fun setMuted(value: Boolean) {
        synchronized(segmentLock) {
            muted = value
            if (value) {
                segmenter.reset()
                while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
            }
        }
        // Muting is also an immediate playback stop: never keep speaking an
        // already-generated answer after the user has muted the offline session.
        if (value) OfflineShraddhaVoiceRuntime.stop()
    }

    private fun decodeSegment(pcm: FloatArray, epoch: Long, language: IndicConformerRuntime.Language) {
        val context = appContext ?: run {
            pcm.fill(0f)
            synchronized(segmentLock) { if (sessionEpoch.get() == epoch) decoding.set(false) }
            return
        }
        scope.launch {
            try {
                if (!running.get() || sessionEpoch.get() != epoch || muted) return@launch
                val transcript = IndicConformerRuntime.transcribe(context, language, pcm).trim()
                if (!running.get() || sessionEpoch.get() != epoch || muted) return@launch
                if (transcript.isBlank()) {
                    emitStatus("No speech recognized • keep speaking", epoch)
                    return@launch
                }
                emitTranscript(transcript, epoch)
                PersistentChatMemory.record(context, "User", transcript)
                // Resolve deterministic Hindi/Sanskrit/English intents before invoking the
                // local LLM. This produces a proposal only; privileged actions still require
                // the existing confirmation/operator flow and are never executed here.
                val commandProposal = OfflineCommandEngine.recognize(transcript)
                val operatorCommand = OfflineUniversalCommandParser.parse(transcript)
                if (commandProposal != null || operatorCommand.step != null) {
                    if (commandRepeatGate.shouldSuppress(transcript)) {
                        emitStatus("यह command अभी-अभी पहचानी गई थी; duplicate review रोका गया है। Microphone चालू है।", epoch)
                        return@launch
                    }
                    val recognizedSummary = commandProposal?.summary ?: operatorCommand.message
                    val proposalText = "ऑफलाइन कमांड पहचानी गई: $recognizedSummary. इसे चलाने से पहले स्पष्ट अनुमति और पुष्टि आवश्यक है।"
                    PersistentChatMemory.record(context, "Assistant", proposalText)
                    emitBrainResponse(proposalText, epoch)
                    speakLocally(context, proposalText, OfflineShraddhaVoiceRuntime.Language.valueOf(language.name), epoch,
                        "Offline command recognized • Shraddha replied aloud",
                        "Offline command recognized, but local speech output failed")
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
                            emitStatus("Offline command ready • review it and tap कमांड चलाएँ to confirm", epoch)
                        }.onFailure {
                            emitStatus("Offline command recognized • open Operator to review and confirm", epoch)
                        }
                    } else {
                        emitStatus("Offline command recognized • this action needs its dedicated safe confirmation flow", epoch)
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
                    emitBrainResponse(notice, epoch)
                    speakLocally(context, notice, OfflineShraddhaVoiceRuntime.Language.valueOf(language.name), epoch,
                        "Speech recognized • setup guidance spoken aloud",
                        "Speech recognized, but local voice is unavailable; install this language's offline voice")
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
                if (!running.get() || sessionEpoch.get() != epoch || muted) return@launch
                if (!brainOutcome.successful || brainOutcome.usedCloud) {
                    val fallbackText = brainOutcome.text.ifBlank {
                        "माफ़ कीजिए, मेरा Offline AI model अभी जवाब तैयार नहीं कर पाया। कृपया दोबारा बोलें।"
                    }
                    emitBrainResponse(fallbackText, epoch)
                    speakLocally(context, fallbackText, OfflineShraddhaVoiceRuntime.Language.valueOf(language.name), epoch,
                        "Offline Brain unavailable • fallback reply spoken aloud",
                        "Offline Brain unavailable • local speech output failed")
                    if (brainOutcome.failure != null) emitStatus("Offline Brain did not complete: " + brainOutcome.failure, epoch)
                    return@launch
                }
                val answer = brainOutcome.text
                PersistentChatMemory.record(context, "Assistant", answer)
                emitBrainResponse(answer, epoch)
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
                emitStatus("Offline " + language.label + " • speaking on this phone", epoch)
                speakLocally(context, answer, OfflineShraddhaVoiceRuntime.Language.valueOf(detectedVoiceLanguage), epoch,
                    "Offline " + language.label + " • Brain response spoken",
                    "Offline text response ready; install this language's offline voice library")
            } catch (error: Exception) {
                // Only the session that produced this failure may stop audio or surface it.
                // A late exception after stop/restart must not affect the replacement session.
                if (running.get() && sessionEpoch.get() == epoch) {
                    stop()
                    emitError(error.localizedMessage ?: "Offline speech processing failed.")
                }
            } finally {
                pcm.fill(0f)
                val next = synchronized(segmentLock) {
                    if (!running.get() || sessionEpoch.get() != epoch) {
                        if (sessionEpoch.get() == epoch) {
                            while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
                            decoding.set(false)
                        }
                        null
                    } else if (muted) {
                        while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
                        decoding.set(false)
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
