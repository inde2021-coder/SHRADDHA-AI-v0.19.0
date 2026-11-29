package com.Lia.assistant.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
    private val running = AtomicBoolean(false)
    private val decoding = AtomicBoolean(false)
    private val sessionEpoch = AtomicLong(0)
    private val segmentLock = Any()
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
            onError(status.detail)
            return
        }
        audio = LiveAudioIO(
            onMicChunk = { bytes -> acceptPcm16(bytes, epoch) },
            onMicAmplitude = { },
            onRecordingError = { message ->
                stop()
                onError(message)
            }
        )
        onStatus("Offline ${selectedLanguage.label} ready • microphone stays on-device")
        runCatching { audio?.startRecording() }.onFailure {
            stop()
            onError(it.localizedMessage ?: "Offline microphone could not start.")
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
        else if (dropped) onStatus("Offline decoder busy • queue full; this utterance was discarded. Please pause briefly and repeat.")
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
                    onStatus("No speech recognized • keep speaking")
                    return@launch
                }
                onTranscript(transcript)
                PersistentChatMemory.record(context, "User", transcript)
                // Resolve deterministic Hindi/Sanskrit/English intents before invoking the
                // local LLM. This produces a proposal only; privileged actions still require
                // the existing confirmation/operator flow and are never executed here.
                val commandProposal = OfflineCommandEngine.recognize(transcript)
                val operatorCommand = OfflineUniversalCommandParser.parse(transcript)
                if (commandProposal != null || operatorCommand.step != null) {
                    if (commandRepeatGate.shouldSuppress(transcript)) {
                        onStatus("यह command अभी-अभी पहचानी गई थी; duplicate review रोका गया है। Microphone चालू है।")
                        return@launch
                    }
                    val recognizedSummary = commandProposal?.summary ?: operatorCommand.message
                    val proposalText = "ऑफलाइन कमांड पहचानी गई: $recognizedSummary. इसे चलाने से पहले स्पष्ट अनुमति और पुष्टि आवश्यक है।"
                    PersistentChatMemory.record(context, "Assistant", proposalText)
                    onBrainResponse(proposalText)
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
                            onStatus("Offline command ready • review it and tap कमांड चलाएँ to confirm")
                        }.onFailure {
                            onStatus("Offline command recognized • open Operator to review and confirm")
                        }
                    } else {
                        onStatus("Offline command recognized • this action needs its dedicated safe confirmation flow")
                    }
                    // Keep the offline microphone session active. A short exact-transcript
                    // cooldown above prevents repeated segment proposals without restarting audio.
                    return@launch
                }
                val modelPath = context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE)
                    .getString(MODEL_PATH_KEY, "").orEmpty()
                if (modelPath.isBlank() || !File(modelPath).isFile) {
                    onStatus("Transcript recognized locally. Import an Offline AI .litertlm model for a Shraddha Brain response.")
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
                    onBrainResponse(brainOutcome.text)
                    onStatus("Offline Brain did not complete: " + (brainOutcome.failure ?: "local-only route required"))
                    return@launch
                }
                val answer = brainOutcome.text
                PersistentChatMemory.record(context, "Assistant", answer)
                onBrainResponse(answer)
                // Offline recognition and reasoning remain local. Speak only with an explicitly
                // installed local Shraddha/Piper voice pack; never fall back to Android or cloud TTS.
                val latinLetters = answer.count { it in 'A'..'Z' || it in 'a'..'z' }
                val devanagariLetters = answer.count { it in '\u0900'..'\u097F' }
                val voiceLanguage = when {
                    latinLetters > devanagariLetters ->
                        OfflineShraddhaVoiceRuntime.Language.ENGLISH
                    language == IndicConformerRuntime.Language.HINDI ->
                        OfflineShraddhaVoiceRuntime.Language.HINDI
                    language == IndicConformerRuntime.Language.MARATHI ->
                        OfflineShraddhaVoiceRuntime.Language.MARATHI
                    language == IndicConformerRuntime.Language.SANSKRIT ->
                        OfflineShraddhaVoiceRuntime.Language.SANSKRIT
                    else -> null
                }
                if (voiceLanguage == null) {
                    onStatus("Offline " + language.label + " • text response ready; local branded voice pack is not available for this language")
                } else {
                    val voiceStatus = OfflineShraddhaVoiceRuntime.status(context, voiceLanguage)
                    if (!voiceStatus.ready) {
                        onStatus("Offline " + language.label + " • text response ready; " + voiceStatus.detail)
                    } else {
                        onStatus("Offline " + language.label + " • speaking with local Shraddha voice")
                        OfflineShraddhaVoiceRuntime.speak(context, answer, voiceLanguage) {
                            running.get() && sessionEpoch.get() == epoch
                        }.onSuccess {
                                onStatus("Offline " + language.label + " • Brain response ready")
                            }
                            .onFailure { failure ->
                                onStatus("Offline text response ready; local voice playback failed: " +
                                    (failure.localizedMessage ?: "unknown audio error"))
                            }
                    }
                }
            } catch (error: Exception) {
                // A decoder/LLM failure must not leave the microphone recording indefinitely.
                // Stop first to invalidate queued segments and release AudioRecord, then surface it.
                stop()
                onError(error.localizedMessage ?: "Offline speech processing failed.")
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
        onStatus("Offline microphone stopped")
    }

    @Synchronized
    fun release() {
        stop()
        scope.cancel()
        appContext = null
    }
}
