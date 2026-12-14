package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PawariCorpusRegistryTest {

    @Test
    fun openBibleStoriesIsFreeButKeptSeparateUntilDialectReview() {
        val source = PawariCorpusRegistry.get("open-bible-stories-powari")
        assertNotNull(source)
        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, source?.accessState)
        assertTrue(source?.description?.contains("CC BY-SA 4.0") == true)
        assertTrue(source?.locality?.contains("exact Balaghat–Seoni match not established") == true)
    }

    @Test
    fun powariHanaIsReferenceOnlyUntilRightsAreGranted() {
        val source = PawariCorpusRegistry.get("powari-hana-chhayabai-paradhi")
        assertNotNull(source)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, source?.accessState)
        assertTrue(source?.description?.contains("does not grant redistribution") == true)
    }

    @Test
    fun freePowariReferenceSourcesRemainClearlyUnverifiedOrPermissionGated() {
        val dictionary = PawariCorpusRegistry.get("languageknow-powari-60")
        val stories = PawariCorpusRegistry.get("devghar-powari-stories")
        val audio = PawariCorpusRegistry.get("open-bible-stories-powari-audio")

        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, dictionary?.accessState)
        assertTrue(dictionary?.description?.contains("awaiting native-speaker review") == true)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, stories?.accessState)
        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, audio?.accessState)
    }

    @Test
    fun powariUsesStableInternalIdAndCorrectIsoCode() {
        assertEquals("pwr", PawariLanguagePack.LANGUAGE_ID)
        assertEquals(PawariLanguagePack.LANGUAGE_ID, PawariLanguagePack.ISO_639_3)
    }

    @Test
    fun historicalReferenceLexiconHasSixtyAttributedEntriesAndNoLocalityClaim() {
        assertEquals(60, PawariReferenceLexicon.entries.size)
        assertEquals(60, PawariReferenceLexicon.entries.map { it.form }.distinct().size)
        assertTrue(PawariReferenceLexicon.SOURCE_URL.contains("languageknow.com"))
        assertTrue(PawariReferenceLexicon.SOURCE_CREDIT.contains("Grierson-derived"))
    }

    @Test
    fun powariPromptAcknowledgesGyandeepBibliographyWithoutInventingLanguageData() {
        val prompt = PawariLanguagePack.promptInstructions(PawariDialectProfile.BALAGHAT_MP)
        assertTrue(prompt.contains("पवारी ज्ञानदीप"))
        assertTrue(prompt.contains("2011 Powar Jagruti"))
        assertTrue(prompt.contains("Dr. S. B. Kulkarni"))
        assertTrue(prompt.contains("not word entries or grammar rules"))
    }

    @Test
    fun pawariGyandeepIsAReferenceLeadNotApprovedTrainingCorpus() {
        val source = PawariCorpusRegistry.get("pawari-gyandeep-d-b-tembhare")
        assertNotNull(source)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, source?.accessState)
        assertTrue(source?.description?.contains("2011 article") == true)
        assertTrue(source?.description?.contains("1974 book") == true)
        assertTrue(source?.description?.contains("three Powari language sections") == true)
        assertTrue(source?.description?.contains("curated, locality-unverified subset") == true)
        assertTrue(source?.description?.contains("written rights-holder permission") == true)
        assertTrue(source?.url?.contains("archive.org/details/pawari-gyandeep") == true)
    }

    @Test
    fun powariDharoharIsRegisteredAs36KulCommunityIdentitySource() {
        val source = PawariCorpusRegistry.get("powari-dharohar-rishi-bisen")
        assertNotNull(source)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, source?.accessState)
        assertTrue(source?.locality?.contains("36-clan Powar/Panwar") == true)
        assertTrue(source?.locality?.contains("Gondia") == true)
        assertTrue(source?.locality?.contains("Bhandara") == true)
    }
    @Test
    fun officialLdcIlPowariCorpusIsListedAsAcquisitionRequired() {
        val source = PawariCorpusRegistry.get("ldcil-mtpc-1501")
        assertNotNull(source)
        assertEquals(PawariCorpusRegistry.AccessState.REQUEST_OR_PURCHASE_REQUIRED, source?.accessState)
        assertTrue(source?.url?.contains("data.ldcil.org") == true)
        assertTrue(source?.locality?.contains("provenance to confirm") == true)
    }

    @Test
    fun seoniDictionaryAndBalaghatLiteratureKeepSeparateProvenance() {
        val seoni = PawariCorpusRegistry.get("seoni-pawari-dictionary")
        val balaghat = PawariCorpusRegistry.get("balaghat-powari-books")
        assertEquals("Seoni, Madhya Pradesh", seoni?.locality)
        assertTrue(balaghat?.locality?.contains("Balaghat") == true)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, seoni?.accessState)
        assertEquals(PawariCorpusRegistry.AccessState.CREATOR_PERMISSION_REQUIRED, balaghat?.accessState)
    }

    @Test
    fun speechAndArchiveLeadsRequireLocalityAndLicenceReview() {
        val vaani = PawariCorpusRegistry.get("project-vaani-mp")
        val archive = PawariCorpusRegistry.get("ciil-national-tape-archive")
        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, vaani?.accessState)
        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, archive?.accessState)
        assertTrue(vaani?.locality?.contains("Balaghat/Seoni") == true)
        assertTrue(archive?.locality?.contains("not yet identified") == true)
    }

    @Test
    fun researchPortalIsNotAutomaticallyTreatedAsLicensedTrainingData() {
        val source = PawariCorpusRegistry.get("powari-shodh-patrika")
        assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, source?.accessState)
        assertTrue(source?.description?.contains("commercial-use restrictions") == true)
    }

    @Test
    fun governmentAndCommunityArchiveLeadsDoNotClaimToBeApprovedCorpus() {
        val district = PawariCorpusRegistry.get("balaghat-district-language-reference")
        val sppel = PawariCorpusRegistry.get("ciil-sppel-community-archive")
        val adivaani = PawariCorpusRegistry.get("adivaani-community-partnership")

        listOf(district, sppel, adivaani).forEach { source ->
            assertNotNull(source)
            assertEquals(PawariCorpusRegistry.AccessState.REVIEW_LOCALITY_AND_LICENCE, source?.accessState)
        }
        assertTrue(district?.description?.contains("not a modern") == true)
        assertTrue(sppel?.locality?.contains("not yet submitted or accepted") == true)
        assertTrue(adivaani?.description?.contains("not an existing Powari corpus") == true)
    }
}
