package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguagePreferenceTest {
    @Test fun configuredLanguageAliasesNormalizeConsistently() {
        assertEquals(LanguagePreference.AUTO, LanguagePreference.fromString("auto-detect"))
        assertEquals(LanguagePreference.HINDI, LanguagePreference.fromString("hi-IN"))
        assertEquals(LanguagePreference.HINGLISH, LanguagePreference.fromString("hi-en"))
        assertEquals(LanguagePreference.ENGLISH, LanguagePreference.fromString("en-IN"))
        assertEquals(LanguagePreference.MARATHI, LanguagePreference.fromString("mr-IN"))
        assertEquals(LanguagePreference.MARATHI, LanguagePreference.fromString("mr_IN"))
        assertEquals(LanguagePreference.ENGLISH, LanguagePreference.fromString("en-US"))
        assertEquals(LanguagePreference.MARATHI, LanguagePreference.fromString("mr-MH"))
        assertEquals(LanguagePreference.HINDI, LanguagePreference.fromString("hi-Latn"))
        assertEquals(LanguagePreference.HINGLISH, LanguagePreference.fromString("hindi_english"))
        assertEquals(LanguagePreference.SANSKRIT, LanguagePreference.fromString("sa-IN"))
        listOf("hin").forEach { assertEquals(LanguagePreference.HINDI, LanguagePreference.fromString(it)) }
        listOf("eng").forEach { assertEquals(LanguagePreference.ENGLISH, LanguagePreference.fromString(it)) }
        listOf("mar").forEach { assertEquals(LanguagePreference.MARATHI, LanguagePreference.fromString(it)) }
        listOf("san").forEach { assertEquals(LanguagePreference.SANSKRIT, LanguagePreference.fromString(it)) }
        listOf("hindi-english", "hindi english", "hindi+english").forEach { assertEquals(LanguagePreference.HINGLISH, LanguagePreference.fromString(it)) }
        listOf("pawari", "pawri", "powari", "powri", "pawaro", "powaro", "pav", "pwr", "पवारी", "पोवारी")
            .forEach { assertEquals(it, LanguagePreference.PAWARI, LanguagePreference.fromString(it)) }
    }

    @Test fun unknownLanguageNeverCreatesAnUnsupportedPreference() {
        assertEquals(LanguagePreference.AUTO, LanguagePreference.fromString("unsupported-language"))
    }
}
