package com.Lia.assistant.voice

import org.junit.Assert.assertTrue
import org.junit.Test

class IndicConformerRuntimeConfigurationTest {
    @Test fun hindiAndSanskritPacksRequirePinnedModelAndTokenizerDigests() {
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.HINDI))
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.SANSKRIT))
    }

    @Test fun EnglishParakeetPackIsAvailableThroughSharedOfflineLanguageSelector() {
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.ENGLISH))
    }

    @Test fun MarathiModelAndTokenizerHavePinnedDigests() {
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.MARATHI))
    }
}
