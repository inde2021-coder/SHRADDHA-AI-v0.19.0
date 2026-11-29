package com.Lia.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional on-device Piper/VITS voice output. Model weights are user supplied and never
 * downloaded implicitly. This runtime has no network client and never falls back to Android TTS.
 */
object OfflineShraddhaVoiceRuntime {
    enum class Language(val folder: String) { HINDI("hi"), ENGLISH("en") }
    data class Status(val ready: Boolean, val detail: String)

    @Volatile private var activeTrack: AudioTrack? = null
    private val playbackLock = Any()
    private val speaking = AtomicBoolean(false)

    private fun directory(context: Context, language: Language) =
        File(context.applicationContext.filesDir, "shraddha_voice/${language.folder}")

    fun status(context: Context, language: Language): Status {
        val dir = directory(context, language)
        val model = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        val metadata = File(dir, "model.onnx.json")
        if (!model.isFile || model.length() !in 1..350L * 1024L * 1024L) {
            return Status(false, "Local ${language.name.lowercase()} Shraddha voice model is not installed.")
        }
        if (!tokens.isFile || tokens.length() !in 1..20L * 1024L * 1024L ||
            !espeak.isDirectory || !metadata.isFile) {
            return Status(false, "Voice pack is incomplete. Required: model.onnx, model.onnx.json, tokens.txt and espeak-ng-data/.")
        }
        return Status(true, "Verified file layout found for local ${language.name.lowercase()} voice. Voice identity/license still depends on the supplied model.")
    }

    /** Synthesize and play locally. Call from a background dispatcher. */
    fun speak(context: Context, text: String, language: Language): Result<Unit> = runCatching {
        require(speaking.compareAndSet(false, true)) { "Local voice is already speaking." }
        try {
            val clean = text.trim().take(2000)
            require(clean.isNotBlank()) { "Speech text is empty." }
            val status = status(context, language)
            check(status.ready) { status.detail }
            val dir = directory(context, language)
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, "model.onnx").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
            )
            val tts = OfflineTts(config = config)
            try {
                val generated = tts.generate(clean, sid = 0, speed = 1.0f)
                require(generated.sampleRate in 8000..96000 && generated.samples.isNotEmpty() &&
                    generated.samples.size <= generated.sampleRate * 90) {
                    "Local voice output is empty or exceeds the 90-second safety limit."
                }
                val pcm = ShortArray(generated.samples.size) { index ->
                    (generated.samples[index].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                playPcm(pcm, generated.sampleRate)
                pcm.fill(0)
                generated.samples.fill(0f)
            } finally {
                tts.release()
            }
        } finally {
            speaking.set(false)
        }
    }

    private fun playPcm(samples: ShortArray, sampleRate: Int) {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This device does not support the local voice audio format." }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 16_384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED) {
            track.release()
            "Local voice audio output could not be initialized."
        }
        synchronized(playbackLock) {
            activeTrack?.let { runCatching { it.pause(); it.flush(); it.stop(); it.release() } }
            activeTrack = track
        }
        try {
            val completed = CountDownLatch(1)
            track.setNotificationMarkerPosition(samples.size)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(audioTrack: AudioTrack) { completed.countDown() }
                override fun onPeriodicNotification(audioTrack: AudioTrack) = Unit
            })
            track.play()
            var offset = 0
            while (offset < samples.size) {
                val count = minOf(4096, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "Local voice playback was interrupted." }
                offset += written
            }
            val maxWaitSeconds = samples.size.toLong() / sampleRate + 6L
            check(completed.await(maxWaitSeconds, TimeUnit.SECONDS)) {
                "Local voice playback did not finish before its timeout."
            }
            track.stop()
        } finally {
            synchronized(playbackLock) {
                if (activeTrack === track) activeTrack = null
            }
            runCatching { track.release() }
        }
    }

    fun stop() {
        synchronized(playbackLock) {
            activeTrack?.let { track ->
                activeTrack = null
                runCatching { track.pause(); track.flush(); track.stop(); track.release() }
            }
        }
    }
}
