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
        assertEquals(LanguagePreference.SANSKRIT, LanguagePreference.fromString("sa-IN"))
        listOf("pawari", "pawri", "powari", "powri", "pawaro", "powaro", "pav", "pwr", "पवारी", "पोवारी")
            .forEach { assertEquals(it, LanguagePreference.PAWARI, LanguagePreference.fromString(it)) }
    }

    @Test fun unknownLanguageNeverCreatesAnUnsupportedPreference() {
        assertEquals(LanguagePreference.AUTO, LanguagePreference.fromString("unsupported-language"))
    }
}
