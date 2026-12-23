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
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.HINGLISH, "ENGLISH"))
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.ENGLISH,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.ENGLISH, "HINGLISH")
        )
    }

    @Test
    fun autoVoiceRoutesAllUniquelyDetectedConfiguredLanguages() {
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.HINDI,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "HINDI")
        )
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(null, "HINGLISH"))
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
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.MARATHI,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "MARATHI")
        )
        assertEquals(
            OfflineShraddhaVoiceRuntime.Language.SANSKRIT,
            MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "SANSKRIT")
        )
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.AUTO, "MIXED"))
    }

    @Test
    fun powariVoiceNeverSubstitutesAnotherLanguage() {
        assertNull(MobileSpeechOutput.resolveVoiceLanguage(LanguagePreference.PAWARI, "HINDI"))
    }
}
