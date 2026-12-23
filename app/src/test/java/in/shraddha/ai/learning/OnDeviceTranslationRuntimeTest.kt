package `in`.shraddha.ai.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceTranslationRuntimeTest {
    @Test fun supportsOnlyVerifiedProductLanguages() {
        assertTrue(OnDeviceTranslationRuntime.supportedLanguages().containsAll(setOf("en", "hi", "mr")))
        assertFalse(OnDeviceTranslationRuntime.supportedLanguages().contains("sa"))
        assertFalse(OnDeviceTranslationRuntime.supportedLanguages().contains("pav"))
    }

    @Test fun resolvesSupportedLanguageTagsWithoutCaseSensitivity() {
        assertNotNull(OnDeviceTranslationRuntime.resolveLanguageCode("HI"))
        assertNotNull(OnDeviceTranslationRuntime.resolveLanguageCode("mr"))
        assertNotNull(OnDeviceTranslationRuntime.resolveLanguageCode("en"))
    }

    @Test fun rejectsUnknownAndUnverifiedDialectTags() {
        assertNull(OnDeviceTranslationRuntime.resolveLanguageCode("sa"))
        assertNull(OnDeviceTranslationRuntime.resolveLanguageCode("pav"))
        assertNull(OnDeviceTranslationRuntime.resolveLanguageCode("xx"))
    }

    @Test fun onlyAllowsDifferentSupportedLanguagePairs() {
        assertTrue(OnDeviceTranslationRuntime.isSupportedPair("hi", "en"))
        assertTrue(OnDeviceTranslationRuntime.isSupportedPair("mr", "hi"))
        assertFalse(OnDeviceTranslationRuntime.isSupportedPair("hi", "hi"))
        assertFalse(OnDeviceTranslationRuntime.isSupportedPair("pav", "hi"))
    }
}
