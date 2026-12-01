package com.Lia.assistant.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Device-only IndicConformer checks.
 *
 * Model packs must already be installed and SHA-256 verified in Voice > Offline ASR.
 * Real-speech tests require a user-provided, consented 16 kHz mono Float32 little-endian
 * PCM fixture and an expected phrase supplied through instrumentation arguments:
 * shraddha_asr_<hi|mr|sa>_pcm_f32=/absolute/device/path/phrase.f32
 * shraddha_asr_<hi|mr|sa>_expected=<short expected transcript>
 *
 * Missing fixtures are explicitly reported as skipped; silence decode is only a native
 * initialization smoke test and is never counted as speech-recognition quality evidence.
 */
@RunWith(AndroidJUnit4::class)
class IndicConformerDeviceSmokeTest {
    private fun verifyNativeDecoder(language: IndicConformerRuntime.Language) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val status = IndicConformerRuntime.status(context, language)
        assumeTrue(
            "${language.label} offline pack must be downloaded and SHA-256 verified first: ${status.detail}",
            status.availability == IndicConformerRuntime.Availability.READY
        )
        val result = runCatching {
            IndicConformerRuntime.transcribe(context, language, FloatArray(16_000))
        }
        if (result.isFailure) {
            assertTrue(
                "Native inference failed before the expected silence/no-words result: ${result.exceptionOrNull()?.message}",
                result.exceptionOrNull()?.message?.contains("returned no words", ignoreCase = true) == true
            )
        }
    }

    private fun verifyRealSpeech(language: IndicConformerRuntime.Language) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val code = language.code
        val args = InstrumentationRegistry.getArguments()
        val fixturePath = args.getString("shraddha_asr_${code}_pcm_f32")
        val expectedPhrase = args.getString("shraddha_asr_${code}_expected")
        assumeTrue(
            "Real ${language.label} speech fixture not supplied; pass shraddha_asr_${code}_pcm_f32 and shraddha_asr_${code}_expected.",
            !fixturePath.isNullOrBlank() && !expectedPhrase.isNullOrBlank()
        )
        val fixture = File(requireNotNull(fixturePath))
        assumeTrue("Speech fixture does not exist on device: $fixture", fixture.isFile)
        val bytes = fixture.readBytes()
        require(bytes.size in 4..(16_000 * 60 * 4) && bytes.size % 4 == 0) {
            "Speech fixture must contain 1 sample–60 seconds of Float32 PCM."
        }
        val pcm = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm)
        try {
            val status = IndicConformerRuntime.status(context, language)
            assumeTrue(
                "${language.label} offline pack must be downloaded and SHA-256 verified first: ${status.detail}",
                status.availability == IndicConformerRuntime.Availability.READY
            )
            val transcript = IndicConformerRuntime.transcribe(context, language, pcm)
            val normalizedTranscript = transcript.lowercase().replace(Regex("[\\p{P}\\p{S}\\s]+"), "")
            val normalizedExpected = requireNotNull(expectedPhrase).lowercase()
                .replace(Regex("[\\p{P}\\p{S}\\s]+"), "")
            assertTrue(
                "Offline ${language.label} transcript did not contain expected phrase. Actual: '$transcript'",
                normalizedExpected.isNotBlank() && normalizedTranscript.contains(normalizedExpected)
            )
        } finally {
            pcm.fill(0f)
            bytes.fill(0)
        }
    }

    @Test fun hindiNativeDecoderInitializesOffline() = verifyNativeDecoder(IndicConformerRuntime.Language.HINDI)
    @Test fun marathiNativeDecoderInitializesOffline() = verifyNativeDecoder(IndicConformerRuntime.Language.MARATHI)
    @Test fun sanskritNativeDecoderInitializesOffline() = verifyNativeDecoder(IndicConformerRuntime.Language.SANSKRIT)

    @Test fun hindiRealSpeechIsRecognizedOffline() = verifyRealSpeech(IndicConformerRuntime.Language.HINDI)
    @Test fun marathiRealSpeechIsRecognizedOffline() = verifyRealSpeech(IndicConformerRuntime.Language.MARATHI)
    @Test fun sanskritRealSpeechIsRecognizedOffline() = verifyRealSpeech(IndicConformerRuntime.Language.SANSKRIT)
}
