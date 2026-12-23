package com.Lia.assistant.voice.mithi

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** One local Charvi engine shared by online and offline AI replies. */
object MithiTinyCharviRuntime {
    private val lock=Any()
    private val mutex=Mutex()
    private val epoch=AtomicLong(0L)
    @Volatile private var engine:MithiTinyCharviEngine?=null
    @Volatile private var activeTrack:AudioTrack?=null

    fun isInstalled(context:Context):Boolean=MithiTinyAssetManager.isInstalled(context)

    fun stop() {
        epoch.incrementAndGet()
        runCatching { engine?.stop() }
        val track=synchronized(lock) { activeTrack.also { activeTrack=null } }
        if(track!=null) {
            runCatching { track.pause() }; runCatching { track.flush() }
            runCatching { track.stop() }; runCatching { track.release() }
        }
    }

    suspend fun speak(context:Context,text:String,language:String,shouldContinue:()->Boolean={true}):Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                mutex.withLock { speakLocked(context.applicationContext,text,language,shouldContinue) }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
        }

    private suspend fun speakLocked(context:Context,text:String,language:String,shouldContinue:()->Boolean) {
        val clean=text.trim().take(2000)
        require(clean.isNotBlank()) { "Speech text is empty." }
        val lang=language.trim().lowercase().takeIf { it=="hi"||it=="en" }
            ?:throw IllegalArgumentException("Charvi supports Hindi and English only.")
        val expectedEpoch=epoch.get()
        val playbackJob=currentCoroutineContext()[Job]
        fun playbackActive():Boolean =
            playbackJob?.isActive != false && epoch.get()==expectedEpoch && shouldContinue()
        check(playbackActive()) { "Speech was cancelled." }

        var local=engine
        if(local==null||!local.isInitialized()) {
            check(MithiTinyAssetManager.isInstalled(context)) {
                "Free Charvi voice is not installed. Open Voice > Offline Voice Library and download the model first."
            }
            local=MithiTinyCharviEngine(context)
            check(local.initialize()) { "Charvi ONNX model could not initialize." }
            engine=local
        }

        val rate=local.getSampleRate()
        val minBuffer=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer>0) { "This phone cannot open 24 kHz mono audio output." }
        val track=AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minBuffer*2,8192))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        var frames=0L
        synchronized(lock) { activeTrack=track }
        try {
            check(playbackActive()) { "Speech was cancelled." }
            track.play()
            val sink=object:TtsAudioSink {
                override fun onAudioAvailable(samples:FloatArray):Boolean {
                    if(!playbackActive()||samples.isEmpty()) { samples.fill(0f); return false }
                    if(frames+samples.size>rate.toLong()*90L) { samples.fill(0f); return false }
                    val pcm=ShortArray(samples.size) { (samples[it].coerceIn(-1f,1f)*32767f).toInt().toShort() }
                    samples.fill(0f)
                    try {
                        var offset=0
                        while(offset<pcm.size) {
                            if(!playbackActive())return false
                            val written=track.write(pcm,offset,pcm.size-offset,AudioTrack.WRITE_BLOCKING)
                            if(written<=0)return false
                            offset+=written
                        }
                        frames+=pcm.size
                        return true
                    } finally { pcm.fill(0) }
                }
                override fun isCancelled():Boolean=!playbackActive()
                override fun getSampleRate():Int=rate
            }
            local.synthesize(
                SynthesisRequest(
                    text = clean,
                    voice = "mithi:$lang:charvi",
                    speed = 1.0f,
                    language = lang,
                    isCancelled = { !playbackActive() }
                ),
                sink
            )
            check(playbackActive()) { "Speech was cancelled." }
            check(frames>0L) { "Charvi produced no audio samples." }
            withTimeout(95000L) {
                while((track.playbackHeadPosition.toLong() and 0xffffffffL)<frames) {
                    check(playbackActive()) { "Speech was cancelled." }
                    delay(20L)
                }
            }
        } finally {
            synchronized(lock) { if(activeTrack===track)activeTrack=null }
            runCatching { track.pause() }; runCatching { track.flush() }
            runCatching { track.stop() }; runCatching { track.release() }
        }
    }
}
