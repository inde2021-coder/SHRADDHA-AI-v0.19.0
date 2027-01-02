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
import com.Lia.assistant.voice.mithi.MithiTinyAssetManager
import com.Lia.assistant.voice.mithi.MithiTinyCharviRuntime
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.NovaPreferences

/** Local-only Indic microphone pipeline; no network client or cloud fallback exists here. */
class OfflineIndicVoiceSession(
    private val onStatus: (String) -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onBrainResponse: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onAdultModeControl: (String) -> String? = { null },
    private val adultModeEnabled: () -> Boolean = { false }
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

    private fun isEnglishUi(context: Context): Boolean =
        NovaPreferences.getString(context.applicationContext, NovaPreferences.Keys.LANGUAGE, LanguagePreference.HINDI.name) == LanguagePreference.ENGLISH.name

    // Prefer the APK-bundled, checksum-verified Charvi Hindi-English voice. If it
    // cannot initialize, fall back only to a verified local Piper/system voice.
    private fun speakLocally(
        context: Context,
        text: String,
        language: OfflineShraddhaVoiceRuntime.Language,
        epoch: Long,
        successMessage: String,
        failureMessage: String
    ) {
        if (muted || !running.get() || sessionEpoch.get() != epoch) return
        // Keep the voice orb in SPEAKING while Charvi/Piper/Android offline TTS
        // is actually playing. VoiceSessionManager maps this shared status to the
        // speaking state and returns to LISTENING on the completion status below.
        emitStatus("Speaking with local Shraddha voice...")
        scope.launch {
            val charviLanguage = when (language) {
                OfflineShraddhaVoiceRuntime.Language.HINDI -> "hi"
                OfflineShraddhaVoiceRuntime.Language.ENGLISH -> "en"
                else -> null
            }
            val charviReady = charviLanguage != null && runCatching {
                val appContext = context.applicationContext
                if (!MithiTinyAssetManager.isInstalled(appContext)) {
                    MithiTinyAssetManager.installBundled(appContext).getOrThrow()
                }
                MithiTinyAssetManager.isInstalled(appContext)
            }.getOrDefault(false)
            val localResult = if (charviReady) {
                MithiTinyCharviRuntime.speak(context, text, charviLanguage!!) {
                    !muted && running.get() && sessionEpoch.get() == epoch
                }
            } else {
                OfflineShraddhaVoiceRuntime.speak(context, text, language)
            }
            if (localResult.isSuccess) {
                if (running.get() && sessionEpoch.get() == epoch) emitStatus(successMessage)
                return@launch
            }

            // If the dedicated Shraddha/Piper pack is not installed, use Android's
            // explicitly offline system voice as a local fallback. MobileSpeechOutput
            // rejects network-only voices and never sends this text to an AI provider.
            val preference = when (language) {
                OfflineShraddhaVoiceRuntime.Language.HINDI -> LanguagePreference.HINDI
                OfflineShraddhaVoiceRuntime.Language.ENGLISH -> LanguagePreference.ENGLISH
                OfflineShraddhaVoiceRuntime.Language.MARATHI -> LanguagePreference.MARATHI
                OfflineShraddhaVoiceRuntime.Language.SANSKRIT -> LanguagePreference.SANSKRIT
            }
            MobileSpeechOutput.speak(
                context = context,
                text = text,
                detectedLanguage = language.name,
                preferredLanguage = preference
            ) { speechResult ->
                if (running.get() && sessionEpoch.get() == epoch) {
                    emitStatus(speechResult.fold(
                        { successMessage + " • Android offline voice" },
                        { failureMessage + ": " + (it.localizedMessage ?: "offline voice unavailable") }
                    ))
                }
            }
        }
    }
    private val pendingSegments = ArrayDeque<FloatArray>()
    private val segmenter = OfflineSpeechSegmenter()
    private val commandRepeatGate = OfflineCommandRepeatGate()
    private var selectedLanguage = IndicConformerRuntime.Language.HINDI
    private var autoDetectLanguage = false
    private var appContext: Context? = null
    private var audio: LiveAudioIO? = null
    @Volatile private var muted = false

    @Synchronized
    fun start(
        context: Context,
        language: IndicConformerRuntime.Language,
        verifiedStatus: IndicConformerRuntime.Status? = null,
        autoDetect: Boolean = false
    ) {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required for offline voice."
        }
        if (!running.compareAndSet(false, true)) return
        val epoch = sessionEpoch.incrementAndGet()
        appContext = context.applicationContext
        selectedLanguage = language
        autoDetectLanguage = autoDetect
        commandRepeatGate.reset()
        val status = verifiedStatus ?: IndicConformerRuntime.status(context, language)
        require(status.language == language) { "Verified offline model status belongs to a different language." }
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
        emitStatus(if (isEnglishUi(context)) {
            if (autoDetectLanguage) "Offline Hindi-English auto-detection is ready • microphone stays on this phone" else "Offline ${selectedLanguage.label} is ready • microphone stays on this phone"
        } else {
            if (autoDetectLanguage) "Hindi-English की ऑफलाइन भाषा पहचान तैयार है • आवाज़ फ़ोन पर ही रहेगी" else "ऑफलाइन ${selectedLanguage.label} तैयार है • आवाज़ फ़ोन पर ही रहेगी"
        })
        runCatching { audio?.startRecording() }.onFailure {
            stop()
            emitError(it.localizedMessage ?: "Offline microphone could not start.")
        }
    }

    private fun acceptPcm16(bytes: ByteArray, epoch: Long) {
        if (!running.get() || muted || sessionEpoch.get() != epoch || bytes.size < 2) return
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
        else if (dropped) emitStatus(if (isEnglishUi(appContext ?: return)) "Offline decoder is busy • this utterance was discarded. Pause briefly and repeat." else "ऑफलाइन आवाज़ पहचान व्यस्त है • यह वाक्य छूट गया। थोड़ा रुककर दोबारा बोलें।")
    }

    private fun decodeSegment(pcm: FloatArray, epoch: Long, language: IndicConformerRuntime.Language) {
        val context = appContext ?: run {
            pcm.fill(0f)
            synchronized(segmentLock) { if (sessionEpoch.get() == epoch) decoding.set(false) }
            return
        }
        scope.launch {
            try {
                if (!running.get() || muted || sessionEpoch.get() != epoch) return@launch
                val recognition = if (autoDetectLanguage) {
                    IndicConformerRuntime.transcribeAuto(context, pcm)
                } else {
                    IndicConformerRuntime.AutoTranscript(IndicConformerRuntime.transcribe(context, language, pcm), language)
                }
                val utteranceLanguage = recognition.language
                val transcript = recognition.text.trim()
                if (!running.get() || muted || sessionEpoch.get() != epoch) return@launch
                if (transcript.isBlank()) {
                    emitStatus(if (isEnglishUi(context)) "No speech recognized • keep speaking" else "आवाज़ समझ नहीं आई • बोलना जारी रखें")
                    return@launch
                }
                emitTranscript(transcript)
                if (GitaVoiceLesson.isStopCommand(transcript)) {
                    MobileSpeechOutput.stop()
                    GitaVoiceLesson.reset()
                    val stoppedReply = if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) {
                        "I stopped the Bhagavad Gita recitation."
                    } else {
                        "गीता का पाठ रोक दिया।"
                    }
                    emitBrainResponse(stoppedReply)
                    emitStatus(stoppedReply)
                    speakLocally(
                        context,
                        stoppedReply,
                        OfflineShraddhaVoiceRuntime.Language.valueOf(utteranceLanguage.name),
                        epoch,
                        if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "Recitation stopped" else "पाठ रोक दिया",
                        if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "Local voice unavailable" else "स्थानीय आवाज़ उपलब्ध नहीं है"
                    )
                    return@launch
                }
                val gitaReply = GitaVoiceLesson.render(context, transcript)
                if (gitaReply != null) {
                    emitBrainResponse(gitaReply)
                    MobileSpeechOutput.speak(context, gitaReply, "HINDI", LanguagePreference.HINDI) { result ->
                        if (running.get() && sessionEpoch.get() == epoch) {
                            emitStatus(if (result.isSuccess) "गीता का पाठ पूरा हुआ" else "गीता का पाठ रुका या स्थानीय आवाज़ उपलब्ध नहीं है")
                        }
                    }
                    return@launch
                }
                val libraryReply = com.Lia.assistant.ui.screens.plugins.openLibraryFromCommand(context, transcript)
                if (libraryReply != null) {
                    emitBrainResponse(libraryReply)
                    val replyLanguage = if (libraryReply.any { it in '\\u0900'..'\\u097F' })
                        OfflineShraddhaVoiceRuntime.Language.HINDI
                    else OfflineShraddhaVoiceRuntime.Language.ENGLISH
                    speakLocally(context, libraryReply, replyLanguage, epoch,
                        "Library command processed", "Library command processed; speech unavailable")
                    return@launch
                }
                val adultControlReply = onAdultModeControl(transcript)
                if (adultControlReply != null) {
                    PersistentChatMemory.record(context, "User", transcript)
                    PersistentChatMemory.record(context, "Assistant", adultControlReply)
                    emitBrainResponse(adultControlReply)
                    speakLocally(context, adultControlReply, OfflineShraddhaVoiceRuntime.Language.valueOf(utteranceLanguage.name), epoch,
                        "Hidden voice mode control processed • local reply spoken",
                        "Hidden voice mode control processed • local speech output unavailable")
                    return@launch
                }
                PersistentChatMemory.record(context, "User", transcript)
                // Resolve deterministic Hindi/Sanskrit/English intents before invoking the
                // local LLM. This produces a proposal only; privileged actions still require
                // the existing confirmation/operator flow and are never executed here.
                val commandProposal = OfflineCommandEngine.recognize(transcript)
                val operatorCommand = OfflineUniversalCommandParser.parse(transcript)
                if (commandProposal != null || operatorCommand.step != null) {
                    if (commandRepeatGate.shouldSuppress(transcript)) {
                        emitStatus(if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "This command was just recognized; duplicate review was suppressed. The microphone is still listening." else "यह command अभी-अभी पहचानी गई थी; duplicate review रोका गया है। Microphone चालू है।")
                        return@launch
                    }
                    val recognizedSummary = commandProposal?.summary ?: operatorCommand.message
                    val proposalText = if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "Offline command recognized: $recognizedSummary. Explicit permission and confirmation are required before it can run." else "ऑफलाइन कमांड पहचानी गई: $recognizedSummary. इसे चलाने से पहले स्पष्ट अनुमति और पुष्टि आवश्यक है।"
                    PersistentChatMemory.record(context, "Assistant", proposalText)
                    emitBrainResponse(proposalText)
                    speakLocally(context, proposalText, OfflineShraddhaVoiceRuntime.Language.valueOf(utteranceLanguage.name), epoch,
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
                            emitStatus(if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "Offline command is ready • review it and tap Run Command to confirm" else "Offline command ready • review it and tap कमांड चलाएँ to confirm")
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
                    val notice = if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) {
                        "I heard you. Shraddha’s offline AI brain model is not installed yet, so I cannot prepare a full answer offline. Please install the offline AI model in Settings."
                    } else {
                        "आपकी बात मुझे सुनाई दी। Shraddha का Offline AI model अभी install नहीं है, इसलिए मैं पूरा जवाब तैयार नहीं कर पा रही हूँ। कृपया Settings में जाकर Offline AI model install करें।"
                    }
                    emitBrainResponse(notice)
                    speakLocally(context, notice, OfflineShraddhaVoiceRuntime.Language.valueOf(utteranceLanguage.name), epoch,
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
                            "User voice transcript (" + utteranceLanguage.label + "): $transcript\n" +
                                (if (adultModeEnabled()) {
                                    "HIDDEN ADULT MODE ON: the user explicitly enabled it by voice and confirmed they are 18 or older in this active voice session. Handle mature consensual-adult topics, sexual health, adult humor, non-veg/double-meaning language and profanity plainly and without moralizing, subject to local model safety capabilities. Never involve minors, exploitation, coercion or non-consensual sexual content. "
                                } else {
                                    "HIDDEN ADULT MODE OFF: use standard assistant behavior. "
                                }) +
                                "Respond naturally in the same language. This is local-only; do not claim device actions."
                        )
                    })
                )
                if (!running.get() || muted || sessionEpoch.get() != epoch) return@launch
                if (!brainOutcome.successful || brainOutcome.usedCloud) {
                    val fallbackText = brainOutcome.text.ifBlank {
                        if (utteranceLanguage == IndicConformerRuntime.Language.ENGLISH) "Sorry, my offline AI model could not prepare an answer. Please try again." else "माफ़ कीजिए, मेरा Offline AI model अभी जवाब तैयार नहीं कर पाया। कृपया दोबारा बोलें।"
                    }
                    emitBrainResponse(fallbackText)
                    speakLocally(context, fallbackText, OfflineShraddhaVoiceRuntime.Language.valueOf(utteranceLanguage.name), epoch,
                        "Offline Brain unavailable • fallback reply spoken aloud",
                        "Offline Brain unavailable • local speech output failed")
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
                    utteranceLanguage == IndicConformerRuntime.Language.MARATHI -> "MARATHI"
                    utteranceLanguage == IndicConformerRuntime.Language.SANSKRIT -> "SANSKRIT"
                    else -> "HINDI"
                }
                emitStatus("Offline " + utteranceLanguage.label + " • speaking on this phone")
                speakLocally(context, answer, OfflineShraddhaVoiceRuntime.Language.valueOf(detectedVoiceLanguage), epoch,
                    "Offline " + utteranceLanguage.label + " • Brain response spoken",
                    "Offline text response ready; install this language's offline voice library")
            } catch (error: Exception) {
                // A single utterance/model failure is recoverable: keep the active
                // AudioRecord session alive so the user can pause and repeat instead
                // of having to restart the microphone after every transient decode.
                if (running.get() && !muted && sessionEpoch.get() == epoch) {
                    val detail = error.localizedMessage?.take(180)?.takeIf { it.isNotBlank() }
                    val message = if (isEnglishUi(context)) {
                        "This offline utterance could not be processed" + (detail?.let { ": $it" } ?: "") + ". The microphone is still listening; please repeat."
                    } else {
                        "यह ऑफलाइन वाक्य समझा नहीं जा सका" + (detail?.let { ": $it" } ?: "") + "। Microphone चालू है; कृपया दोबारा बोलें।"
                    }
                    emitStatus(message)
                }
            } finally {
                pcm.fill(0f)
                val next = synchronized(segmentLock) {
                    if (!running.get() || muted || sessionEpoch.get() != epoch) {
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
    fun setMuted(value: Boolean) {
        muted = value
        if (value) {
            // Discard partial and queued utterances so unmuting cannot replay captured speech.
            segmenter.reset()
            synchronized(segmentLock) {
                while (pendingSegments.isNotEmpty()) pendingSegments.removeFirst().fill(0f)
            }
            OfflineShraddhaVoiceRuntime.stop()
            MithiTinyCharviRuntime.stop()
            MobileSpeechOutput.stop()
            emitStatus("Microphone muted")
        } else if (running.get()) {
            emitStatus("Microphone unmuted")
        }
    }

    @Synchronized
    fun stop() {
        commandRepeatGate.reset()
        muted = false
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
        MithiTinyCharviRuntime.stop()
        MobileSpeechOutput.stop()
        GitaVoiceLesson.reset()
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
