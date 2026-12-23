package `in`.shraddha.ai.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageModelCapabilityCatalogTest {
    @Test fun catalogCoversAllSixConfiguredLanguageModes() {
        assertEquals(setOf("hi", "hi-en", "en", "sa", "mr", "pav"), LanguageModelCapabilityCatalog.languages.map { it.code }.toSet())
    }
    @Test fun hindiAndSanskritAsrAreDownloadableButNotClaimedInstalled() {
        listOf("hi", "sa").forEach { code ->
            val item = requireNotNull(LanguageModelCapabilityCatalog.get(code))
            assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD, item.asrState)
            assertEquals(LanguageModelCapabilityCatalog.State.USER_IMPORT_REQUIRED, item.ttsState)
        }
        assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD,
            requireNotNull(LanguageModelCapabilityCatalog.get("hi")).translationState)
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED,
            requireNotNull(LanguageModelCapabilityCatalog.get("sa")).translationState)
    }

    @Test fun offlineAndroidTranslationIsAvailableOnlyForEnglishHindiMarathi() {
        listOf("en", "hi", "mr").forEach { code ->
            assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).translationState)
        }
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED,
            requireNotNull(LanguageModelCapabilityCatalog.get("sa")).translationState)
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED,
            requireNotNull(LanguageModelCapabilityCatalog.get("pav")).translationState)
    }
    @Test fun integratedLocalTtsProfilesRequireAnImportedVerifiedPack() {
        listOf("hi", "en", "sa").forEach { code ->
            assertEquals(
                LanguageModelCapabilityCatalog.State.USER_IMPORT_REQUIRED,
                requireNotNull(LanguageModelCapabilityCatalog.get(code)).ttsState
            )
        }
        // Marathi IndicF5 remains a candidate, not an integrated runtime.
        assertEquals(
            LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED,
            requireNotNull(LanguageModelCapabilityCatalog.get("mr")).ttsState
        )
    }
    @Test fun marathiAsrIsDownloadableBecauseBothArtifactDigestsArePinned() {
        assertEquals(LanguageModelCapabilityCatalog.State.READY_TO_DOWNLOAD, requireNotNull(LanguageModelCapabilityCatalog.get("mr")).asrState)
    }
    @Test fun hinglishIsTextFirstUntilBilingualSpeechModelsAreVerified() {
        val item = requireNotNull(LanguageModelCapabilityCatalog.get("hi-en"))
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED, item.asrState)
        assertEquals(LanguageModelCapabilityCatalog.State.NOT_AVAILABLE, item.ttsState)
        assertTrue(item.note.contains("never substitute a Hindi-only voice"))
        assertEquals(LanguageModelCapabilityCatalog.State.CANDIDATE_NOT_INTEGRATED, item.translationState)
    }
    @Test fun pawariNeverClaimsSupportWithoutCommunityDatasetAndReview() {
        val item = requireNotNull(LanguageModelCapabilityCatalog.get("pav"))
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED, item.asrState)
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED, item.ttsState)
        assertEquals(LanguageModelCapabilityCatalog.State.COMMUNITY_DATA_REQUIRED, item.translationState)
        assertTrue(item.translationCandidate.contains("LDC-IL"))
        assertTrue(item.note.contains("not a speech dataset"))
        assertTrue(item.note.contains("Experimental best-effort Pawari/Powari text replies"))
    }
    @Test fun lookupIsCaseInsensitiveAndUnknownCodesStayUnknown() {
        assertNotNull(LanguageModelCapabilityCatalog.get("HI"))
        assertNotNull(LanguageModelCapabilityCatalog.get("hindi"))
        assertNotNull(LanguageModelCapabilityCatalog.get("hindi_english"))
        assertNotNull(LanguageModelCapabilityCatalog.get("pwr"))
        assertNotNull(LanguageModelCapabilityCatalog.get("mr-IN"))
        assertNull(LanguageModelCapabilityCatalog.get("xx"))
    }
}
