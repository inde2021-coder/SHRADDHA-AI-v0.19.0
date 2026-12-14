package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PawariFolkLiteratureTest {

    @Test
    fun catalogueCoversTheFolkLiteratureGenresListedByTheBook() {
        assertEquals(
            listOf("विवाह गीत", "लोकगीत", "लोकगद्य / कथा", "मुहावरे", "कहावतें", "पहेलियाँ"),
            PawariFolkLiterature.catalogue.map { it.displayName }
        )
    }

    @Test
    fun approvalCannotBeGrantedByConsentOrRightsAlone() {
        val base = PawariFolkLiterature.IntakeRecord(
            genre = PawariFolkLiterature.Genre.FOLK_SONG,
            localityId = PawariDialectProfile.SEONI_MP.id,
            originalText = "speaker-provided text",
            consentRecorded = true,
            rightsCleared = true,
            reviewState = PawariFolkLiterature.ReviewState.CONTRIBUTOR_SUPPLIED
        )
        assertFalse(PawariFolkLiterature.isEligibleForApp(base))
        assertFalse(PawariFolkLiterature.isEligibleForApp(base.copy(
            reviewState = PawariFolkLiterature.ReviewState.SPEAKER_CONFIRMED,
            rightsCleared = false
        )))
        assertFalse(PawariFolkLiterature.isEligibleForApp(base.copy(
            consentRecorded = false,
            reviewState = PawariFolkLiterature.ReviewState.APPROVED_FOR_APP
        )))
        assertTrue(PawariFolkLiterature.isEligibleForApp(base.copy(
            reviewState = PawariFolkLiterature.ReviewState.APPROVED_FOR_APP
        )))
    }

    @Test
    fun intakeRequiresConsentAndCannotSelfApproveOrClaimRightsClearance() {
        val valid = PawariFolkLiterature.IntakeRecord(
            genre = PawariFolkLiterature.Genre.FOLK_SONG,
            localityId = PawariDialectProfile.BALAGHAT_MP.id,
            originalText = "speaker supplied words",
            consentRecorded = true
        )
        assertTrue(PawariFolkLiterature.isValidContribution(valid))
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(consentRecorded = false)))
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(rightsCleared = true)))
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(
            reviewState = PawariFolkLiterature.ReviewState.APPROVED_FOR_APP
        )))
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(localityId = "unknown-area")))
    }

    @Test
    fun intakeRequiresStableProvenanceMetadata() {
        val valid = PawariFolkLiterature.IntakeRecord(
            genre = PawariFolkLiterature.Genre.IDIOM,
            localityId = PawariDialectProfile.GONDIA_MH.id,
            originalText = "speaker supplied idiom",
            consentRecorded = true
        )
        assertTrue(valid.recordId.isNotBlank())
        assertTrue(valid.createdAtEpochMs > 0L)
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(recordId = "")))
        assertFalse(PawariFolkLiterature.isValidContribution(valid.copy(createdAtEpochMs = 0L)))
    }

    @Test
    fun intakeRejectsOversizedTextInsteadOfSilentlyTruncatingIt() {
        val valid = PawariFolkLiterature.IntakeRecord(
            genre = PawariFolkLiterature.Genre.PROVERB,
            localityId = PawariDialectProfile.SEONI_MP.id,
            originalText = "x".repeat(2_001),
            consentRecorded = true
        )
        assertFalse(PawariFolkLiterature.isValidContribution(valid))
    }

    @Test
    fun allFourLocalityPartitionsAreSupportedAndDistinct() {
        val ids = PawariDialectProfile.values().map { it.id }
        assertEquals(4, ids.distinct().size)
        assertTrue(ids.contains("pawari-balaghat-mp"))
        assertTrue(ids.contains("pawari-seoni-mp"))
        assertTrue(ids.contains("powari-gondia-mh"))
        assertTrue(ids.contains("powari-bhandara-mh"))
    }

    @Test
    fun catalogueDoesNotPretendThatCopyrightedFolkTextsWereImported() {
        val prompt = PawariFolkLiterature.promptContext()
        assertTrue(prompt.contains("metadata only"))
        assertTrue(prompt.contains("Do not invent or attribute songs"))
        assertTrue(prompt.contains("consent and rights"))
        assertFalse(prompt.contains("approved folk song text"))
    }

    @Test
    fun approvalRequiresSeparateSpeakerReviewAndRightsClearance() {
        val record = PawariFolkLiterature.IntakeRecord(
            genre = PawariFolkLiterature.Genre.PROVERB,
            localityId = PawariDialectProfile.BALAGHAT_MP.id,
            originalText = "user supplied proverb",
            consentRecorded = true,
            rightsCleared = false
        )
        assertEquals(PawariFolkLiterature.ReviewState.CONTRIBUTOR_SUPPLIED, record.reviewState)
        assertFalse(record.rightsCleared)
        assertEquals("pawari-balaghat-mp", record.localityId)
        assertFalse(PawariFolkLiterature.isEligibleForApp(record))
        val approved = record.copy(
            consentRecorded = true,
            rightsCleared = true,
            reviewState = PawariFolkLiterature.ReviewState.APPROVED_FOR_APP
        )
        assertTrue(PawariFolkLiterature.isEligibleForApp(approved))
    }
}
