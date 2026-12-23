package com.Lia.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.voice.mithi.MithiTinyAssetManager
import com.Lia.assistant.voice.mithi.MithiTinyCharviRuntime
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone-only speech output: verified local Piper first, then installed offline Android voice. */
object MobileSpeechOutput {
    private data class PendingSpeech(
        val epoch: Long,
        val callback: (Result<Unit>) -> Unit,
        val completed: AtomicBoolean = AtomicBoolean(false)
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speechLock = Any()
    private val speechEpoch = AtomicLong(0L)
    private val activeTts = AtomicReference<TextToSpeech?>(null)
    private val activeCompletion = AtomicReference<PendingSpeech?>(null)

    /** Explicit selection wins; AUTO speaks only when the detector uniquely identifies Hindi or English. */
    internal fun resolveVoiceLanguage(
        preferredLanguage: LanguagePreference?,
        detectedLanguage: String
    ): OfflineShraddhaVoiceRuntime.Language? = when (preferredLanguage) {
        LanguagePreference.HINDI, LanguagePreference.HINGLISH -> OfflineShraddhaVoiceRuntime.Language.HINDI
        LanguagePreference.ENGLISH -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
        LanguagePreference.MARATHI -> OfflineShraddhaVoiceRuntime.Language.MARATHI
        LanguagePreference.SANSKRIT -> OfflineShraddhaVoiceRuntime.Language.SANSKRIT
        LanguagePreference.PAWARI -> null
        LanguagePreference.AUTO -> when (detectedLanguage.trim().uppercase(Locale.ROOT)) {
            "HINDI", "HINGLISH" -> OfflineShraddhaVoiceRuntime.Language.HINDI
            "ENGLISH" -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
            else -> null
        }
        null -> when (detectedLanguage.trim().uppercase(Locale.ROOT)) {
            "HINDI", "HINGLISH" -> OfflineShraddhaVoiceRuntime.Language.HINDI
            "ENGLISH" -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
            "MARATHI" -> OfflineShraddhaVoiceRuntime.Language.MARATHI
            "SANSKRIT" -> OfflineShraddhaVoiceRuntime.Language.SANSKRIT
            else -> null
        }
    }

    private fun complete(request: PendingSpeech, result: Result<Unit>) {
        if (!request.completed.compareAndSet(false, true)) return
        activeCompletion.compareAndSet(request, null)
        scope.launch(Dispatchers.Main.immediate) {
            runCatching { request.callback(result) }
        }
    }

    /** Stops both the local Piper track and any temporary Android offline TTS engine. */
    fun stop() {
        val (engine, request) = synchronized(speechLock) {
            speechEpoch.incrementAndGet()
            OfflineShraddhaVoiceRuntime.stop()
            MithiTinyCharviRuntime.stop()
            activeTts.getAndSet(null) to activeCompletion.getAndSet(null)
        }
        runCatching { engine?.stop() }
        runCatching { engine?.shutdown() }
        request?.let {
            complete(it, Result.failure(CancellationException("Speech stopped by the user.")))
        }
    }

    /** Backward-compatible entry point for existing callers that do not pass a preferred language. */
    fun speak(
        context: Context,
        text: String,
        detectedLanguage: String = LanguageDetector.detect(text),
        done: (Result<Unit>) -> Unit = {}
    ) = speak(context, text, detectedLanguage, null, done)

    fun speak(
        context: Context,
        text: String,
        detectedLanguage: String,
        preferredLanguage: LanguagePreference?,
        done: (Result<Unit>) -> Unit
    ) {
        val clean = text.trim().take(2000)
        val (request, previousEngine, previousRequest) = synchronized(speechLock) {
            val next = speechEpoch.incrementAndGet()
            OfflineShraddhaVoiceRuntime.stop()
            MithiTinyCharviRuntime.stop()
            val oldEngine = activeTts.getAndSet(null)
            val oldRequest = activeCompletion.getAndSet(null)
            val current = PendingSpeech(next, done)
            activeCompletion.set(current)
            Triple(current, oldEngine, oldRequest)
        }
        runCatching { previousEngine?.stop() }
        runCatching { previousEngine?.shutdown() }
        previousRequest?.let {
            complete(it, Result.failure(CancellationException("Speech was replaced by a newer request.")))
        }
        if (clean.isBlank()) {
            complete(request, Result.failure(IllegalArgumentException("Speech text is empty.")))
            return
        }
        if (preferredLanguage == LanguagePreference.PAWARI) {
            complete(request, Result.failure(IllegalStateException(
                "Dedicated Balaghat–Seoni Pawari TTS is not installed or verified. Text reply is available; Hindi/Marathi voice substitution is disabled."
            )))
            return
        }

        val language = resolveVoiceLanguage(preferredLanguage, detectedLanguage)
        if (language == null) {
            complete(request, Result.failure(IllegalStateException(
                "Automatic voice language is ambiguous or not verified. Select Hindi, English, Marathi or Sanskrit; the text reply remains available."
            )))
            return
        }
        val appContext = context.applicationContext
        scope.launch {
            if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return@launch
            // Prefer Charvi for Hindi and English; retain existing local voice fallbacks.
            if (language == OfflineShraddhaVoiceRuntime.Language.HINDI ||
                language == OfflineShraddhaVoiceRuntime.Language.ENGLISH) {
                val charviReady = runCatching {
                    MithiTinyAssetManager.isInstalled(appContext)
                }.getOrDefault(false)
                if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return@launch
                if (charviReady) {
                    val charviResult = try {
                        MithiTinyCharviRuntime.speak(
                            appContext,
                            clean,
                            if (language == OfflineShraddhaVoiceRuntime.Language.HINDI) "hi" else "en"
                        ) {
                            speechEpoch.get() == request.epoch && activeCompletion.get() === request
                        }
                    } catch (cancelled: CancellationException) {
                        // A stopped/replaced speech request must never fall through to another voice.
                        throw cancelled
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                    if (charviResult.isSuccess) {
                        if (speechEpoch.get() == request.epoch && activeCompletion.get() === request) {
                            complete(request, Result.success(Unit))
                        }
                        return@launch
                    }
                    if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return@launch
                }
            }
            val localReady = runCatching {
                OfflineShraddhaVoiceRuntime.status(appContext, language).ready
            }.getOrDefault(false)
            if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return@launch
            if (localReady) {
                val localResult = runCatching {
                    OfflineShraddhaVoiceRuntime.speak(appContext, clean, language) {
                        speechEpoch.get() == request.epoch && activeCompletion.get() === request
                    }.getOrThrow()
                }
                if (localResult.isSuccess) {
                    if (speechEpoch.get() == request.epoch) complete(request, Result.success(Unit))
                    return@launch
                }
            }
            if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (speechEpoch.get() == request.epoch && activeCompletion.get() === request) {
                    speakWithInstalledOfflineEngine(context, clean, localeFor(language), request)
                }
            }
        }
    }

    private fun localeFor(language: OfflineShraddhaVoiceRuntime.Language): Locale = when (language) {
        OfflineShraddhaVoiceRuntime.Language.HINDI -> Locale("hi", "IN")
        OfflineShraddhaVoiceRuntime.Language.MARATHI -> Locale("mr", "IN")
        OfflineShraddhaVoiceRuntime.Language.SANSKRIT -> Locale("sa", "IN")
        OfflineShraddhaVoiceRuntime.Language.ENGLISH -> Locale("en", "IN")
    }

    private fun speakWithInstalledOfflineEngine(
        context: Context,
        text: String,
        locale: Locale,
        request: PendingSpeech
    ) {
        fun finish(result: Result<Unit>, engine: TextToSpeech? = null) {
            if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) return
            if (engine != null) activeTts.compareAndSet(engine, null)
            complete(request, result)
        }
        try {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context.applicationContext) { status ->
                val tts = engine
                try {
                if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) {
                    tts?.shutdown()
                    return@TextToSpeech
                }
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    tts?.shutdown()
                    finish(Result.failure(IllegalStateException("Phone speech engine could not start.")))
                    return@TextToSpeech
                }
                val offlineVoice = tts.voices
                    ?.filter { voice ->
                        voice.locale.language.equals(locale.language, true) &&
                            !voice.features.contains(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS)
                    }
                    ?.sortedBy { it.name }
                    ?.firstOrNull()
                if (offlineVoice == null) {
                    tts.shutdown()
                    val opened = runCatching {
                        context.startActivity(
                            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.isSuccess
                    finish(Result.failure(IllegalStateException(
                        if (opened) "इस भाषा की offline voice library डाउनलोड करें। डाउनलोड पूरा होने के बाद Shraddha बोल सकेगी।"
                        else "इस फोन में ${locale.displayLanguage} की offline voice library उपलब्ध नहीं है। Android Text-to-Speech settings में voice data install करें।"
                    )))
                    return@TextToSpeech
                }
                val accepted = synchronized(speechLock) {
                    if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) false
                    else {
                        activeTts.set(tts)
                        true
                    }
                }
                if (!accepted) {
                    tts.shutdown()
                    return@TextToSpeech
                }
                if (runCatching { tts.voice = offlineVoice }.isFailure) {
                    activeTts.compareAndSet(tts, null)
                    tts.shutdown()
                    finish(Result.failure(IllegalStateException("Installed offline voice could not be selected.")))
                    return@TextToSpeech
                }
                if (speechEpoch.get() != request.epoch || activeCompletion.get() !== request) {
                    activeTts.compareAndSet(tts, null)
                    tts.shutdown()
                    return@TextToSpeech
                }
                val utteranceId = UUID.randomUUID().toString()
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) {
                        if (id != utteranceId) return
                        tts.shutdown()
                        finish(Result.success(Unit), tts)
                    }
                    @Deprecated("Deprecated by Android")
                    override fun onError(id: String?) {
                        if (id != utteranceId) return
                        tts.shutdown()
                        finish(Result.failure(IllegalStateException("Phone offline voice playback failed.")), tts)
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        if (id != utteranceId) return
                        tts.shutdown()
                        finish(Result.failure(IllegalStateException("Phone offline voice playback failed ($errorCode).")), tts)
                    }
                })
                if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId) == TextToSpeech.ERROR) {
                    tts.shutdown()
                    finish(Result.failure(IllegalStateException("Phone offline voice rejected the text.")), tts)
                }
                } catch (error: Throwable) {
                    tts?.let {
                        activeTts.compareAndSet(it, null)
                        runCatching { it.shutdown() }
                    }
                    finish(Result.failure(error), tts)
                }
            }
        } catch (error: Throwable) {
            finish(Result.failure(error))
        }
    }
}
