package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageDetectorTest {

    @Test
    fun testBlankAndEmpty() {
        assertEquals("UNKNOWN", LanguageDetector.detect(""))
        assertEquals("UNKNOWN", LanguageDetector.detect("   "))
    }

    @Test
    fun oversizedMessagesDoNotRunLanguageDetection() {
        val detection = LanguageDetector.analyze("hello ".repeat(900))
        assertEquals("UNKNOWN", detection.primaryLanguage)
        assertEquals("low", detection.confidence)
    }

    @Test
    fun testDevanagariHindi() {
        assertEquals("HINDI", LanguageDetector.detect("नमस्ते, आप कैसे हैं?"))
        assertEquals("HINDI", LanguageDetector.detect("नमस्ते"))
        assertEquals("HINDI", LanguageDetector.detect("क्या हाल है"))
    }

    @Test
    fun testHinglishShortAndLong() {
        assertEquals("HINGLISH", LanguageDetector.detect("kya haal hai yaar"))
        assertEquals("HINGLISH", LanguageDetector.detect("bhai suno"))
        assertEquals("HINGLISH", LanguageDetector.detect("mujhe madad chahiye"))
        assertEquals("HINGLISH", LanguageDetector.detect("aaj mausam kaisa hai aur baarish hogi kya"))
    }

    @Test
    fun singleMarkerIsLowConfidenceButMultipleMarkersAreMediumConfidence() {
        assertEquals("low", LanguageDetector.analyze("hello").confidence)
        assertEquals("medium", LanguageDetector.analyze("what's the weather").confidence)
        assertEquals("medium", LanguageDetector.analyze("मला पाणी पाहिजे").confidence)
    }

    @Test
    fun detectedLanguagesSelectMatchingVoiceModel() {
        assertEquals("hi", LanguageDetector.toVoiceModelLanguage("HINDI"))
        assertEquals("hi", LanguageDetector.toVoiceModelLanguage("hi-IN"))
        assertNull(LanguageDetector.toVoiceModelLanguage("HINGLISH"))
        assertEquals("en", LanguageDetector.toVoiceModelLanguage("ENGLISH"))
        assertNull(LanguageDetector.toVoiceModelLanguage("MARATHI"))
        assertNull(LanguageDetector.toVoiceModelLanguage("SANSKRIT"))
        assertNull(LanguageDetector.toVoiceModelLanguage("POWARI"))
        assertNull(LanguageDetector.toVoiceModelLanguage("UNKNOWN"))
    }

    @Test
    fun shortClearHindiAndEnglishTurnsStillSelectTheirConfiguredVoice() {
        assertEquals("en", LanguageDetector.toVoiceModelLanguage(LanguageDetector.detect("hello")))
        assertEquals("hi", LanguageDetector.toVoiceModelLanguage(LanguageDetector.detect("हैं")))
    }

    @Test
    fun mixedLanguageTurnsDoNotSelectAnUnsupportedSingleLanguageVoice() {
        assertEquals("HINGLISH", LanguageDetector.detect("नमस्ते hello"))
        assertEquals("HINGLISH", LanguageDetector.detect("hello bhai"))
        assertEquals("HINGLISH", LanguageDetector.detect("नमस्ते आप hello"))
        assertNull(LanguageDetector.toVoiceModelLanguage(LanguageDetector.detect("नमस्ते hello")))
        assertNull(LanguageDetector.toVoiceModelLanguage(LanguageDetector.detect("hello bhai")))
        assertEquals("UNKNOWN", LanguageDetector.detect("मला please help"))
    }

    @Test
    fun detectsMultipleScriptsAndFlagsCodeSwitching() {
        val mixed = LanguageDetector.analyze("नमस्ते hello")
        assertTrue(mixed.isCodeSwitched)
        assertTrue(mixed.scripts.contains("DEVANAGARI"))
        assertTrue(mixed.scripts.contains("LATIN"))
    }

    @Test
    fun detectedHindiEnglishCodeSwitchDoesNotTriggerLanguageClarification() {
        val detection = LanguageDetector.analyze("नमस्ते hello")
        val hint = detection.promptHint()
        assertTrue(detection.isCodeSwitched)
        assertTrue(hint.lowercase().contains("mirror the user's evident language mixture"))
        assertTrue(hint.contains("avoid requesting clarification when the mixture is clear"))
    }

    @Test
    fun detectedHinglishEnglishCodeSwitchIsMirrored() {
        val detection = LanguageDetector.analyze("hello bhai")
        val hint = detection.promptHint()
        assertTrue(detection.isCodeSwitched)
        assertTrue(detection.languages.size >= 2)
        assertTrue(hint.lowercase().contains("mirror the user's evident language mixture"))
    }

    @Test
    fun mixedUnsupportedScriptDoesNotSelectAnEnglishVoice() {
        val detection = LanguageDetector.analyze("hello नमस्ते привет")
        assertEquals("UNKNOWN", detection.primaryLanguage)
        assertEquals("low", detection.confidence)
        assertTrue(detection.promptHint().contains("script outside the app's supported automatic language markers"))
    }

    @Test
    fun doesNotClassifyLanguagesOutsideTheAppConfiguration() {
        assertEquals("UNKNOWN", LanguageDetector.detect("નમસ્તે તમે કેમ છો"))
        assertEquals("UNKNOWN", LanguageDetector.detect("ਸਤ ਸ੍ਰੀ ਅਕਾਲ"))
        assertEquals("UNKNOWN", LanguageDetector.detect("வணக்கம் எப்படி இருக்கிறீர்கள்"))
        assertEquals("UNKNOWN", LanguageDetector.detect("నమస్కారం మీరు ఎలా ఉన్నారు"))
    }

    @Test
    fun doesNotMislabelOtherLatinLanguagesAsEnglish() {
        assertEquals("UNKNOWN", LanguageDetector.detect("hola gracias por favor"))
        assertEquals("UNKNOWN", LanguageDetector.detect("bonjour merci vous"))
        assertEquals("UNKNOWN", LanguageDetector.detect("hallo danke bitte"))
    }

    @Test
    fun ambiguousLatinLanguageIsNotAssumedToBeEnglish() {
        val detection = LanguageDetector.analyze("bonjour merci vous")
        assertEquals("UNKNOWN", detection.primaryLanguage)
        assertTrue(detection.promptHint().contains("Do not assume English from script alone"))
    }

    @Test
    fun detectsMarathiRomanizedSpeechWithoutCallingItEnglish() {
        assertEquals("MARATHI", LanguageDetector.detect("mala pani pahije"))
        assertEquals("MARATHI", LanguageDetector.detect("majha ghar ithe ahe"))
        assertEquals("MARATHI", LanguageDetector.detect("mala pani pahije nahi"))
        assertEquals("HINGLISH", LanguageDetector.detect("mujhe pani nahi chahiye"))
    }

    @Test
    fun keepsIndicVowelSignsAndViramaAttachedToLanguageWords() {
        assertEquals("HINDI", LanguageDetector.detect("हैं"))
        assertEquals("MARATHI", LanguageDetector.detect("मला"))
        assertEquals("SANSKRIT", LanguageDetector.detect("गच्छामि"))
    }

    @Test
    fun androidPcWebParityVectorsStayConservativeAcrossScripts() {
        assertEquals("HINGLISH", LanguageDetector.detect("theek ho mujhe batao"))
        assertEquals("HINGLISH", LanguageDetector.detect("tumhe kya chahiye"))
        assertEquals("MARATHI", LanguageDetector.detect("आहेत आणि मला"))
        assertEquals("SANSKRIT", LanguageDetector.detect("भवति गच्छामि"))
        assertEquals("HINGLISH", LanguageDetector.detect("नमस्ते hello"))
        assertEquals("UNKNOWN", LanguageDetector.detect("मला please help"))
        assertEquals("UNKNOWN", LanguageDetector.detect("unfamiliar roman words"))
        assertEquals("UNKNOWN", LanguageDetector.detect("पावरी अज्ञात वाक्य"))
    }

    @Test
    fun detectsMarathiDevanagariUsingLanguageMarkers() {
        assertEquals("MARATHI", LanguageDetector.detect("मला पाणी पाहिजे नाही"))
        assertEquals("MARATHI", LanguageDetector.detect("तुम्ही कुठे आहात"))
    }

    @Test
    fun detectsSanskritUsingDistinctLanguageMarkers() {
        assertEquals("SANSKRIT", LanguageDetector.detect("अहम् विद्यालयं गच्छामि"))
        assertEquals("SANSKRIT", LanguageDetector.detect("तत् अस्ति"))
    }

    @Test
    fun ambiguousPowariDevanagariIsNotAutomaticallyMislabelledHindi() {
        val detection = LanguageDetector.analyze("मी सोताहा टिकट आनुन")
        assertEquals("UNKNOWN", detection.primaryLanguage)
        assertTrue(detection.promptHint().contains("may be Hindi, Marathi, Sanskrit, or Powari"))
    }

    @Test
    fun testEnglish() {
        assertEquals("ENGLISH", LanguageDetector.detect("what's the weather"))
        assertEquals("ENGLISH", LanguageDetector.detect("Can you open YouTube for me please?"))
    }
}
