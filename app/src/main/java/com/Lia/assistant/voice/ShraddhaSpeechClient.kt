package com.Lia.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Shraddha's dedicated speech output client.
 * The gateway proxies to a self-hosted, licensed bilingual voice model and returns
 * mono PCM signed-16 little-endian audio at 24 kHz. There is deliberately no Google
 * or Android system-TTS fallback.
 */
object ShraddhaSpeechClient {
    @Volatile private var playbackTrack: AudioTrack? = null

    /** Plays the configured custom Shraddha PCM voice. No Android or Google TTS is used. */
    fun speak(context: Context, text: String, language: String, done: (Result<Unit>) -> Unit = {}) {
        synthesize(context, text, language) { result ->
            result.fold(
                onSuccess = { pcm ->
                    runCatching {
                        stopPlayback()
                        val track = AudioTrack.Builder()
                            .setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(24_000)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build()
                            )
                            .setBufferSizeInBytes(pcm.size)
                            .setTransferMode(AudioTrack.MODE_STATIC)
                            .build()
                        check(track.state == AudioTrack.STATE_INITIALIZED) { "Shraddha audio output could not be initialized" }
                        val written = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                        check(written == pcm.size) { "Shraddha audio output was incomplete" }
                        // AudioTrack has copied the static PCM payload; clear the response buffer.
                        pcm.fill(0)
                        playbackTrack = track
                        track.setNotificationMarkerPosition(pcm.size / 2)
                        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                            override fun onMarkerReached(audioTrack: AudioTrack) {
                                if (playbackTrack === audioTrack) playbackTrack = null
                                runCatching { audioTrack.stop() }
                                audioTrack.release()
                            }
                            override fun onPeriodicNotification(audioTrack: AudioTrack) = Unit
                        })
                        track.play()
                    }.fold(
                        onSuccess = { done(Result.success(Unit)) },
                        onFailure = { error ->
                            pcm.fill(0)
                            stopPlayback()
                            done(Result.failure(error))
                        }
                    )
                },
                onFailure = { done(Result.failure(it)) }
            )
        }
    }

    fun stopPlayback() {
        val current = playbackTrack
        playbackTrack = null
        if (current != null) {
            runCatching { current.stop() }
            runCatching { current.release() }
        }
    }

    private const val MAX_PCM_BYTES = 2_880_000 // 60 seconds of mono 24 kHz signed-16 PCM

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .build()

    fun synthesize(
        context: Context,
        text: String,
        language: String,
        done: (Result<ByteArray>) -> Unit
    ) {
        if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
            done(Result.failure(IllegalStateException("Online AI is disabled. Speech text was not sent to the voice gateway.")))
            return
        }
        val clean = text.trim().take(6000)
        if (clean.isBlank()) {
            done(Result.failure(IllegalArgumentException("Speech text is empty")))
            return
        }
        val config = com.Lia.assistant.data.VoiceGatewaySettings.get(context)
        if (config.readError != null) {
            done(Result.failure(IllegalStateException(config.readError)))
            return
        }
        if (config.baseUrl.isBlank() || config.gatewayToken.isBlank()) {
            done(Result.failure(IllegalStateException("Secure voice backend is not configured")))
            return
        }
        val voiceModelLanguage = LanguageDetector.toVoiceModelLanguage(language)
        if (voiceModelLanguage == null) {
            done(Result.failure(IllegalArgumentException("Only verified Hindi and English voice models are configured; unsupported language substitution is disabled.")))
            return
        }
        val body = JSONObject()
            .put("text", clean)
            .put("language", voiceModelLanguage)
            .toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(config.baseUrl.trimEnd('/') + "/api/voice/synthesize")
            .header("Authorization", "Bearer ${config.gatewayToken}")
            .post(body)
            .build()
        if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
            done(Result.failure(IllegalStateException("Online AI consent was revoked before speech synthesis.")))
            return
        }
        val call = http.newCall(request)
        runCatching { `in`.shraddha.ai.future.OnlineAiRequestRegistry.register(context, call) }
            .onFailure { done(Result.failure(it)); return }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                `in`.shraddha.ai.future.OnlineAiRequestRegistry.unregister(call)
                done(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try { response.use {
                    if (!`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) {
                        done(Result.failure(IllegalStateException("Online AI consent was revoked while speech synthesis was running. Audio was discarded.")))
                        return
                    }
                    if (!it.isSuccessful) {
                        val message = it.body?.string().orEmpty().take(300)
                        done(Result.failure(IllegalStateException("Shraddha voice engine unavailable (HTTP ${it.code}): ${message.ifBlank { "Check the configured custom TTS service." }}")))
                        return
                    }
                    val type = it.header("Content-Type").orEmpty().lowercase()
                    if (!type.contains("audio/pcm") && !type.contains("application/octet-stream")) {
                        done(Result.failure(IllegalStateException("Voice server returned an unsupported audio format")))
                        return
                    }
                    val body = it.body
                    if (body == null || body.contentLength() == 0L ||
                        body.contentLength() > MAX_PCM_BYTES) {
                        done(Result.failure(IllegalStateException("Voice server returned an empty or oversized PCM response")))
                        return
                    }
                    val output = object : ByteArrayOutputStream() {
                        fun wipe() {
                            buf.fill(0)
                            reset()
                        }
                    }
                    val transferBuffer = ByteArray(16 * 1024)
                    try {
                        body.byteStream().use { input ->
                            while (true) {
                                val count = input.read(transferBuffer)
                                if (count < 0) break
                                if (output.size() > MAX_PCM_BYTES - count) {
                                    throw IllegalStateException("Voice server PCM response exceeds the 60-second limit")
                                }
                                output.write(transferBuffer, 0, count)
                            }
                        }
                        val bytes = output.toByteArray()
                        if (bytes.size !in 2..MAX_PCM_BYTES || bytes.size % 2 != 0) {
                            bytes.fill(0)
                            done(Result.failure(IllegalStateException("Voice server returned invalid PCM audio")))
                            return
                        }
                        done(Result.success(bytes))
                    } catch (error: Exception) {
                        done(Result.failure(error))
                    } finally {
                        transferBuffer.fill(0)
                        output.wipe()
                    }
                } } finally {
                    `in`.shraddha.ai.future.OnlineAiRequestRegistry.unregister(call)
                }
            }
        })
    }
}
