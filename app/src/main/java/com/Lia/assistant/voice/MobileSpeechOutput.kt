package com.Lia.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speechLock = Any()
    private val speechEpoch = AtomicLong(0L)
    private val activeTts = AtomicReference<TextToSpeech?>(null)

    /** Stops both the local Piper track and any temporary Android offline TTS engine. */
    fun stop() {
        val engine = synchronized(speechLock) {
            speechEpoch.incrementAndGet()
            OfflineShraddhaVoiceRuntime.stop()
            activeTts.getAndSet(null)
        }
        runCatching { engine?.stop() }
        runCatching { engine?.shutdown() }
    }

    fun speak(context: Context, text: String, detectedLanguage: String = LanguageDetector.detect(text), done: (Result<Unit>) -> Unit = {}) {
        val (epoch, previousEngine) = synchronized(speechLock) {
            val next = speechEpoch.incrementAndGet()
            OfflineShraddhaVoiceRuntime.stop()
            next to activeTts.getAndSet(null)
        }
        runCatching { previousEngine?.stop() }
        runCatching { previousEngine?.shutdown() }
        val clean = text.trim().take(2000)
        if (clean.isBlank()) {
            done(Result.failure(IllegalArgumentException("Speech text is empty.")))
            return
        }
        val appContext = context.applicationContext
        val language = when {
            detectedLanguage.equals("MARATHI", true) -> OfflineShraddhaVoiceRuntime.Language.MARATHI
            detectedLanguage.equals("SANSKRIT", true) -> OfflineShraddhaVoiceRuntime.Language.SANSKRIT
            detectedLanguage.equals("ENGLISH", true) -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
            else -> OfflineShraddhaVoiceRuntime.Language.HINDI
        }
        scope.launch {
            if (speechEpoch.get() != epoch) return@launch
            val localReady = runCatching { OfflineShraddhaVoiceRuntime.status(appContext, language).ready }.getOrDefault(false)
            if (speechEpoch.get() != epoch) return@launch
            if (localReady) {
                val localResult = runCatching {
                    OfflineShraddhaVoiceRuntime.speak(appContext, clean, language) { speechEpoch.get() == epoch }.getOrThrow()
                }
                if (localResult.isSuccess) {
                    if (speechEpoch.get() == epoch) withContext(Dispatchers.Main) { done(Result.success(Unit)) }
                    return@launch
                }
            }
            if (speechEpoch.get() != epoch) return@launch
            withContext(Dispatchers.Main) {
                if (speechEpoch.get() == epoch) {
                    speakWithInstalledOfflineEngine(context, clean, localeFor(language), epoch, done)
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
        epoch: Long,
        done: (Result<Unit>) -> Unit
    ) {
        val completed = AtomicBoolean(false)
        fun finish(result: Result<Unit>, engine: TextToSpeech? = null) {
            if (speechEpoch.get() != epoch) return
            if (completed.compareAndSet(false, true)) {
                if (engine != null) activeTts.compareAndSet(engine, null)
                done(result)
            }
        }
        try {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context.applicationContext) { status ->
                val tts = engine
                if (speechEpoch.get() != epoch) {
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
                        context.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.isSuccess
                    finish(Result.failure(IllegalStateException(
                        if (opened) "इस भाषा की offline voice library डाउनलोड करें। डाउनलोड पूरा होने के बाद Shraddha बोल सकेगी।"
                        else "इस फोन में ${locale.displayLanguage} की offline voice library उपलब्ध नहीं है। Android Text-to-Speech settings में voice data install करें।"
                    )))
                    return@TextToSpeech
                }
                val accepted = synchronized(speechLock) {
                    if (speechEpoch.get() != epoch) false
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
                if (speechEpoch.get() != epoch) {
                    activeTts.compareAndSet(tts, null)
                    tts.shutdown()
                    return@TextToSpeech
                }
                val utteranceId = UUID.randomUUID().toString()
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) {
                        tts.shutdown()
                        finish(Result.success(Unit), tts)
                    }
                    @Deprecated("Deprecated by Android")
                    override fun onError(id: String?) {
                        tts.shutdown()
                        finish(Result.failure(IllegalStateException("Phone offline voice playback failed.")), tts)
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        tts.shutdown()
                        finish(Result.failure(IllegalStateException("Phone offline voice playback failed ($errorCode).")), tts)
                    }
                })
                if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId) == TextToSpeech.ERROR) {
                    tts.shutdown()
                    finish(Result.failure(IllegalStateException("Phone offline voice rejected the text.")), tts)
                }
            }
        } catch (error: Throwable) {
            finish(Result.failure(error))
        }
    }
}
