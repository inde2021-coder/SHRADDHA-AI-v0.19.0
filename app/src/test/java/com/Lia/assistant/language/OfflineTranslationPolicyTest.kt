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

    @Test fun outputMustBeNonEmptyAndBounded() {
        assertEquals("नमस्ते", OfflineTranslationPolicy.validateOutput("नमस्ते"))
        assertFalse(runCatching { OfflineTranslationPolicy.validateOutput(" ") }.isSuccess)
        assertFalse(runCatching {
            OfflineTranslationPolicy.validateOutput("x".repeat(OfflineTranslationPolicy.MAX_OUTPUT_CHARS + 1))
        }.isSuccess)
    }
}
