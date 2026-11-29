package com.Lia.assistant.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-only native smoke checks. Download the selected model in Voice > Offline ASR
 * before running; absent packs are skipped rather than fetched by the test.
 */
@RunWith(AndroidJUnit4::class)
class IndicConformerDeviceSmokeTest {
    private fun verifyLocalInference(language: IndicConformerRuntime.Language) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val status = IndicConformerRuntime.status(context, language)
        assumeTrue("${language.label} offline pack must be downloaded and SHA-256 verified first: ${status.detail}",
            status.availability == IndicConformerRuntime.Availability.READY)
        val transcript = IndicConformerRuntime.transcribe(context, language, FloatArray(16_000))
        assertNotNull(transcript)
    }

    @Test fun hindiModelLoadsAndRunsOnDeviceWithoutNetworkFallback() {
        verifyLocalInference(IndicConformerRuntime.Language.HINDI)
    }

    @Test fun sanskritModelLoadsAndRunsOnDeviceWithoutNetworkFallback() {
        verifyLocalInference(IndicConformerRuntime.Language.SANSKRIT)
    }
}
