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

    @Test fun pairedPcTranslationSupportsFourLanguagesAndConservativeAutoDetection() {
        assertEquals("hi", OfflineTranslationPolicy.resolvePcSourceCode("auto", "HINDI"))
        assertEquals("en", OfflineTranslationPolicy.resolvePcSourceCode("auto", "ENGLISH"))
        assertEquals("mr", OfflineTranslationPolicy.resolvePcSourceCode("auto", "MARATHI"))
        assertEquals("sa", OfflineTranslationPolicy.resolvePcSourceCode("auto", "SANSKRIT"))
        assertEquals("sa", OfflineTranslationPolicy.resolvePcSourceCode("sa", "UNKNOWN"))
        assertTrue(OfflineTranslationPolicy.canUsePcTranslation("sa", "hi"))
        assertTrue(OfflineTranslationPolicy.canUsePcTranslation("mr", "en"))
        assertFalse(OfflineTranslationPolicy.canUsePcTranslation("pav", "hi"))
        assertFalse(OfflineTranslationPolicy.canUsePcTranslation("sa", "sa"))
        assertFalse(runCatching { OfflineTranslationPolicy.resolvePcSourceCode("auto", "HINGLISH") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolvePcSourceCode("auto", "UNKNOWN") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.resolvePcSourceCode("pav", "UNKNOWN") }.isSuccess)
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

    @Test fun inputAndOutputAreUnicodeNormalizedAndRejectNullCharacters() {
        assertEquals("café", OfflineTranslationPolicy.normalizeInput("cafe\u0301"))
        assertFalse(runCatching { OfflineTranslationPolicy.normalizeInput("hello\u0000world") }.isSuccess)
        assertFalse(runCatching { OfflineTranslationPolicy.validateOutput("hello\u0000world") }.isSuccess)
    }

    @Test fun outputMustBeNonEmptyAndBounded() {
        assertEquals("नमस्ते", OfflineTranslationPolicy.validateOutput("नमस्ते"))
        assertFalse(runCatching { OfflineTranslationPolicy.validateOutput(" ") }.isSuccess)
        assertFalse(runCatching {
            OfflineTranslationPolicy.validateOutput("x".repeat(OfflineTranslationPolicy.MAX_OUTPUT_CHARS + 1))
        }.isSuccess)
    }
}
