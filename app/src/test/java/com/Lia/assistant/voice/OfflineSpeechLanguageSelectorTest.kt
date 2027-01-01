package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineSpeechLanguageSelectorTest {
    @Test fun prefersDevanagariHindiTranscript() {
        assertEquals(
            IndicConformerRuntime.Language.HINDI,
            OfflineSpeechLanguageSelector.select("आप कैसे हैं", "you how are")
        )
    }

    @Test fun prefersEnglishTranscriptForLatinSpeech() {
        assertEquals(
            IndicConformerRuntime.Language.ENGLISH,
            OfflineSpeechLanguageSelector.select("आप how are", "How are you today")
        )
    }

    @Test fun recognizesCommonRomanHindiPhrases() {
        assertEquals(
            IndicConformerRuntime.Language.HINDI,
            OfflineSpeechLanguageSelector.select("mujhe batao kya hai", "tell me what is")
        )
    }

    @Test fun returnsNullWhenNeitherRecognizerProducesText() {
        assertNull(OfflineSpeechLanguageSelector.select("", "  "))
    }
}
