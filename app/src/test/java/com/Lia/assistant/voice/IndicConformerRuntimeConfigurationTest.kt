package com.Lia.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicConformerRuntimeConfigurationTest {
    @Test fun hindiAndSanskritPacksRequirePinnedModelAndTokenizerDigests() {
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.HINDI))
        assertTrue(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.SANSKRIT))
    }

    @Test fun unverifiedMarathiArtifactRemainsBlocked() {
        assertFalse(IndicConformerRuntime.canDownload(IndicConformerRuntime.Language.MARATHI))
    }
}
