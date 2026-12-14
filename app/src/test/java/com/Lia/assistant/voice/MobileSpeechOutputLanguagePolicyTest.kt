package com.Lia.assistant.voice

import com.Lia.assistant.data.LanguagePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobileSpeechOutputLanguagePolicyTest {
    @Test
    fun explicitLanguageSelectionOverridesDetectedTextLanguage() {
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.MARATHI,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.MARATHI, "ENGLISH")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.SANSKRIT,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.SANSKRIT, "HINDI")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.ENGLISH,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.ENGLISH, "MARATHI")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.HINDI,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.HINGLISH, "ENGLISH")
        )
    }

    @Test
    fun autoVoiceOnlyUsesUniquelyDetectedHindiOrEnglish() {
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.HINDI,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "HINDI")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.HINDI,
            MobileSpeechOutput.resolveVoiceLanguage(null, "HINGLISH")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.ENGLISH,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "ENGLISH")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.MARATHI,
            MobileSpeechOutput.resolveVoiceLanguage(null, "MARATHI")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.SANSKRIT,
            MobileSpeechOutput.resolveVoiceLanguage(null, "SANSKRIT")
        )
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "UNKNOWN"))
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "MARATHI"))
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "SANSKRIT"))
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "MIXED"))
    }

    @Test
    fun powariVoiceNeverSubstitutesAnotherLanguage() {
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.PAWARI, "HINDI"))
    }
}
