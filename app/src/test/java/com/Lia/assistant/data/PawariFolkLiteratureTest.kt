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
