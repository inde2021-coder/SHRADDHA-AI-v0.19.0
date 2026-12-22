package `in`.shraddha.ai.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LanguageModelCapabilityCatalogTest {
    @Test fun catalogCoversAllFiveRequestedLanguageGroups() {
        assertEquals(setOf("hi", "en", "sa", "mr", "pav"), LanguageModelCapabilityCatalog.languages.map { it.code }.toSet())
    }

    @Test fun hindiEnglishAndMarathiTranslationModelsAreDownloadable() {
        listOf("hi", "en", "mr").forEach { code ->
            assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).translationState)
        }
    }

    @Test fun sanskritAndPawariTranslationAreNotFalselyMarkedAvailable() {
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED,
            requireNotNull(LanguageModelCapabilityCatalog.get("sa")).translationState)
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED,
            requireNotNull(LanguageModelCapabilityCatalog.get("pav")).translationState)
    }

    @Test fun charviHindiEnglishVoiceCanBeDownloadedAndMarathiSanskritRemainImportGated() {
        listOf("hi", "en").forEach { code ->
            assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).ttsState)
        }
        listOf("mr", "sa").forEach { code ->
            assertEquals(LanguageModelCapabilityCatalog.State.USER_IMPORT_REQUIRED,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).ttsState)
        }
    }

    @Test fun hindiSanskritAndMarathiAsrHavePinnedDownloadPaths() {
        listOf("hi", "sa", "mr").forEach { code ->
            assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).asrState)
        }
    }

    @Test fun englishAsrAndPawariSpeechRemainExplicitlyBlocked() {
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED,
            requireNotNull(LanguageModelCapabilityCatalog.get("en")).asrState)
        val pawari = requireNotNull(LanguageModelCapabilityCatalog.get("pav"))
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED, pawari.asrState)
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED, pawari.ttsState)
        assertTrue(pawari.note.contains("not a speech dataset"))
    }

    @Test fun lookupIsCaseInsensitiveAndUnknownCodesStayUnknown() {
        assertNotNull(LanguageModelCapabilityCatalog.get("HI"))
        assertNull(LanguageModelCapabilityCatalog.get("xx"))
    }
}
