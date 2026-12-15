package com.Lia.assistant.voice

import android.content.Context
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.voice.mithi.MithiTinyCharviRuntime
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hindi/English use local Charvi; other Indic languages require a local Piper pack. No system TTS. */
object MobileSpeechOutput {
    private data class PendingSpeech(
        val epoch:Long,
        val callback:(Result<Unit>)->Unit,
        val completed:AtomicBoolean=AtomicBoolean(false)
    )
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val lock=Any()
    private val speechEpoch=AtomicLong(0L)
    private val active=AtomicReference<PendingSpeech?>(null)

    internal fun resolveVoiceLanguage(
        preferredLanguage:LanguagePreference?,
        detectedLanguage:String
    ):OfflineShraddhaVoiceRuntime.Language? = when(preferredLanguage) {
        LanguagePreference.HINDI,LanguagePreference.HINGLISH -> OfflineShraddhaVoiceRuntime.Language.HINDI
        LanguagePreference.ENGLISH -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
        LanguagePreference.MARATHI -> OfflineShraddhaVoiceRuntime.Language.MARATHI
        LanguagePreference.SANSKRIT -> OfflineShraddhaVoiceRuntime.Language.SANSKRIT
        LanguagePreference.PAWARI -> null
        LanguagePreference.AUTO -> when(detectedLanguage.trim().uppercase(Locale.ROOT)) {
            "HINDI","HINGLISH" -> OfflineShraddhaVoiceRuntime.Language.HINDI
            "ENGLISH" -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
            else -> null
        }
        null -> when(detectedLanguage.trim().uppercase(Locale.ROOT)) {
            "HINDI","HINGLISH" -> OfflineShraddhaVoiceRuntime.Language.HINDI
            "ENGLISH" -> OfflineShraddhaVoiceRuntime.Language.ENGLISH
            "MARATHI" -> OfflineShraddhaVoiceRuntime.Language.MARATHI
            "SANSKRIT" -> OfflineShraddhaVoiceRuntime.Language.SANSKRIT
            else -> null
        }
    }

    private fun complete(request:PendingSpeech,result:Result<Unit>) {
        if(!request.completed.compareAndSet(false,true))return
        active.compareAndSet(request,null)
        scope.launch(Dispatchers.Main.immediate) { runCatching { request.callback(result) } }
    }

    fun stop() {
        val pending=synchronized(lock) {
            speechEpoch.incrementAndGet()
            active.getAndSet(null)
        }
        MithiTinyCharviRuntime.stop()
        OfflineShraddhaVoiceRuntime.stop()
        pending?.let { complete(it,Result.failure(CancellationException("Speech stopped by the user."))) }
    }

    fun speak(
        context:Context,
        text:String,
        detectedLanguage:String=LanguageDetector.detect(text),
        done:(Result<Unit>)->Unit={}
    )=speak(context,text,detectedLanguage,null,done)

    fun speak(
        context:Context,
        text:String,
        detectedLanguage:String,
        preferredLanguage:LanguagePreference?,
        done:(Result<Unit>)->Unit
    ) {
        val clean=text.trim().take(2000)
        val language=resolveVoiceLanguage(preferredLanguage,detectedLanguage)
        val pair=synchronized(lock) {
            val epoch=speechEpoch.incrementAndGet()
            val previous=active.getAndSet(null)
            val current=PendingSpeech(epoch,done)
            active.set(current)
            current to previous
        }
        val request=pair.first
        MithiTinyCharviRuntime.stop()
        OfflineShraddhaVoiceRuntime.stop()
        pair.second?.let { complete(it,Result.failure(CancellationException("Speech was replaced by a newer request."))) }

        if(clean.isBlank()) {
            complete(request,Result.failure(IllegalArgumentException("Speech text is empty.")))
            return
        }
        if(language==null) {
            complete(request,Result.failure(IllegalStateException(
                if(preferredLanguage==LanguagePreference.PAWARI)
                    "Dedicated Balaghat-Seoni Pawari TTS is not installed or verified. No Hindi/Marathi voice substitution."
                else "Automatic voice language is ambiguous or not verified. Select Hindi, Hinglish, English, Marathi or Sanskrit."
            )))
            return
        }

        scope.launch {
            if(speechEpoch.get()!=request.epoch||active.get()!==request)return@launch
            val result=runCatching {
                when(language) {
                    OfflineShraddhaVoiceRuntime.Language.HINDI ->
                        MithiTinyCharviRuntime.speak(context.applicationContext,clean,"hi") {
                            speechEpoch.get()==request.epoch&&active.get()===request
                        }.getOrThrow()
                    OfflineShraddhaVoiceRuntime.Language.ENGLISH ->
                        MithiTinyCharviRuntime.speak(context.applicationContext,clean,"en") {
                            speechEpoch.get()==request.epoch&&active.get()===request
                        }.getOrThrow()
                    else ->
                        OfflineShraddhaVoiceRuntime.speak(context.applicationContext,clean,language) {
                            speechEpoch.get()==request.epoch&&active.get()===request
                        }.getOrThrow()
                }
            }
            if(speechEpoch.get()==request.epoch&&active.get()===request)complete(request,result)
        }
    }
}
