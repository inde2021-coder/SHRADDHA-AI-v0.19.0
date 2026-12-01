package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageDetectorTest {

    @Test
    fun testBlankAndEmpty() {
        assertEquals("UNKNOWN", LanguageDetector.detect(""))
        assertEquals("UNKNOWN", LanguageDetector.detect("   "))
    }

    @Test
    fun testDevanagariHindi() {
        assertEquals("HINDI", LanguageDetector.detect("नमस्ते, आप कैसे हैं?"))
        assertEquals("HINDI", LanguageDetector.detect("क्या हाल है"))
    }

    @Test
    fun detectsMarathiInsteadOfTreatingAllDevanagariAsHindi() {
        assertEquals("MARATHI", LanguageDetector.detect("मला मराठी भाषा आवडते आणि तुम्ही कसे आहात"))
    }

    @Test
    fun detectsClearSanskritText() {
        assertEquals("SANSKRIT", LanguageDetector.detect("अहम् गच्छामि च त्वम् वदसि"))
    }

    @Test
    fun leavesAmbiguousDevanagariUnresolved() {
        assertEquals("DEVANAGARI_UNRESOLVED", LanguageDetector.detect("शुभ दिवस मंगल"))
    }

    @Test
    fun testHinglishShortAndLong() {
        assertEquals("HINGLISH", LanguageDetector.detect("kya haal hai yaar"))
        assertEquals("HINGLISH", LanguageDetector.detect("bhai suno"))
        assertEquals("HINGLISH", LanguageDetector.detect("aaj mausam kaisa hai aur baarish hogi kya"))
    }

    @Test
    fun detectedLanguagesSelectMatchingVoiceModel() {
        assertEquals("hi", LanguageDetector.toVoiceModelLanguage("HINDI"))
        assertEquals("hi", LanguageDetector.toVoiceModelLanguage("hi-IN"))
        assertEquals("mr", LanguageDetector.toVoiceModelLanguage("MARATHI"))
        assertEquals("sa", LanguageDetector.toVoiceModelLanguage("SANSKRIT"))
        assertEquals("en", LanguageDetector.toVoiceModelLanguage("HINGLISH"))
        assertEquals("en", LanguageDetector.toVoiceModelLanguage("ENGLISH"))
        assertEquals("unsupported", LanguageDetector.toVoiceModelLanguage("PAWARI"))
    }

    @Test
    fun unsupportedAndAmbiguousLanguagesHaveNoVoiceFolder() {
        assertNull(LanguageDetector.voiceModelFolderOrNull("PAWARI"))
        assertNull(LanguageDetector.voiceModelFolderOrNull("DEVANAGARI_UNRESOLVED"))
        assertNull(LanguageDetector.voiceModelFolderOrNull("UNKNOWN"))
    }

    @Test
    fun testEnglish() {
        assertEquals("ENGLISH", LanguageDetector.detect("what's the weather"))
        assertEquals("ENGLISH", LanguageDetector.detect("Can you open YouTube for me please?"))
    }
}
