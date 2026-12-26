package com.Lia.assistant.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineTranslationPolicyTest {
    @Test fun onlyIntegratedLanguagesAreAdvertised() {
        assertTrue(OfflineTranslationPolicy.isSupported("en"))
        assertTrue(OfflineTranslationPolicy.isSupported("hi"))
        assertTrue(OfflineTranslationPolicy.isSupported("mr"))
        assertFalse(OfflineTranslationPolicy.isSupported("sa"))
        assertFalse(OfflineTranslationPolicy.isSupported("pav"))
    }

    @Test fun autoSourceUsesOnlyClearSupportedLanguageDetection() {
        assertEquals("hi", OfflineTranslationPolicy.resolveSourceCode("auto", "HINDI"))
        assertEquals("en", OfflineTranslationPolicy.resolveSourceCode("auto", "ENGLISH"))
        assertEquals("mr", OfflineTranslationPolicy.resolveSourceCode("auto", "MARATHI"))
        assertEquals("mr", OfflineTranslationPolicy.resolveSourceCode("mr", "UNKNOWN"))
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("auto", "UNKNOWN") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("auto", "HINGLISH") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("auto", "SANSKRIT") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("auto", "POWARI") }.isSuccess)
    }

    @Test fun translationRequiresBothDistinctInstalledLanguagePacks() {
        val installed = setOf("en", "hi")
        assertTrue(OfflineTranslationPolicy.canTranslate("en", "hi", installed))
        assertFalse(OfflineTranslationPolicy.canTranslate("en", "hi", setOf("hi")))
        assertFalse(OfflineTranslationPolicy.canTranslate("en", "mr", installed))
        assertFalse(OfflineTranslationPolicy.canTranslate("hi", "hi", installed))
        assertFalse(OfflineTranslationPolicy.canTranslate("sa", "hi", installed))
    }

    @Test fun inputIsTrimmedAndBounded() {
        assertEquals("hello", OfflineTranslationPolicy.normalizeInput("  hello  "))
        assertFalse(runCatching { OfflineTranslationPolicy.normalizeInput("  ") }.isSuccess)
        assertFalse(runCatching {
            OfflineTranslationPolicy.normalizeInput("x".repeat(OfflineTranslationPolicy.MAX_INPUT_CHARS + 1))
        }.isSuccess)
    }

    @Test fun manualSourceSelectionIsNormalizedAndUnsupportedCodesFailClosed() {
        assertEquals("hi", OfflineTranslationPolicy.resolveSourceCode(" HI ", "UNKNOWN"))
        assertEquals("en", OfflineTranslationPolicy.resolveSourceCode("EN", "UNKNOWN"))
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("sa", "UNKNOWN") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolveSourceCode("pav", "UNKNOWN") }.isSuccess)
    }

    @Test fun inputAcceptsTheExactConfiguredCharacterLimit() {
        val input = "x".repeat(OfflineTranslationPolicy.MAX_INPUT_CHARS)
        assertEquals(OfflineTranslationPolicy.MAX_INPUT_CHARS, OfflineTranslationPolicy.normalizeInput(input).length)
    }

    @Test fun outputMustBeNonEmptyAndBounded() {
        assertEquals("नमस्ते", OfflineTranslationPolicy.validateOutput("नमस्ते"))
        assertFalse(runCatching { OfflineTranslationPolicy.validateOutput(" ") }.isSuccess)
        assertFalse(runCatching {
            OfflineTranslationPolicy.validateOutput("x".repeat(OfflineTranslationPolicy.MAX_OUTPUT_CHARS + 1))
        }.isSuccess)
    }
}
