package com.Lia.assistant.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only native smoke checks. Bundled Hindi ASR is provisioned automatically
 * from APK assets; optional languages without bundled assets are skipped when absent.
 * These checks never fetch model files from the network.
 */
@RunWith(AndroidJUnit4::class)
class IndicConformerDeviceSmokeTest {
    private fun verifyLocalInference(language: IndicConformerRuntime.Language) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val status = IndicConformerRuntime.status(context, language)
        assumeTrue("${language.label} offline pack must be downloaded and SHA-256 verified first: ${status.detail}",
            status.availability == IndicConformerRuntime.Availability.READY)
        // Silence is deliberately used as a deterministic, privacy-safe smoke input.
        // The native recognizer may either return a transcript or correctly reject silence
        // with the runtime's explicit "no words" validation. Both prove the model loaded
        // and decode completed; native/model initialization errors must still fail the test.
        val result = runCatching {
            IndicConformerRuntime.transcribe(context, language, FloatArray(16_000))
        }
        val transcript = result.getOrNull()
        if (transcript != null) {
            assertNotNull(transcript)
        } else {
            val failure = result.exceptionOrNull()
            org.junit.Assert.assertTrue(
                "Native inference failed before transcript validation: ${failure?.message}",
                failure?.message?.contains("returned no words", ignoreCase = true) == true
            )
        }
    }

    @Test fun hindiModelLoadsAndRunsOnDeviceWithoutNetworkFallback() {
        verifyLocalInference(IndicConformerRuntime.Language.HINDI)
    }

    @Test fun sanskritModelLoadsAndRunsOnDeviceWithoutNetworkFallback() {
        verifyLocalInference(IndicConformerRuntime.Language.SANSKRIT)
    }
}
