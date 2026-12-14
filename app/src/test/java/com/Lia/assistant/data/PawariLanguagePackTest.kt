package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PawariLanguagePackTest {

    @Test
    fun languageIsASeparateSelectablePreference() {
        assertEquals("पोवारी / Powari (36 कुल परमार/पंवार समाज)", LanguagePreference.PAWARI.displayName)
        assertEquals(LanguagePreference.PAWARI, LanguagePreference.fromString("PAWARI"))
    }

    @Test
    fun powariNamesAndLanguageCodesResolveToTheSamePreference() {
        listOf("PAWARI", "Powari", "Pawaro", "Powaro", "pav", "pwr", "पवारी", "पोवारी").forEach { alias ->
            assertEquals(LanguagePreference.PAWARI, LanguagePreference.fromString(alias))
        }
    }

    @Test
    fun localityProfilesRemainDistinctInLanguageInstructions() {
        val balaghat = PawariLanguagePack.promptInstructions(PawariDialectProfile.BALAGHAT_MP)
        val seoni = PawariLanguagePack.promptInstructions(PawariDialectProfile.SEONI_MP)
        assertTrue(balaghat.contains("Balaghat, Madhya Pradesh"))
        assertTrue(seoni.contains("Seoni, Madhya Pradesh"))
        assertFalse(balaghat == seoni)
        assertTrue(balaghat.contains("Keep all four locality partitions separate"))
    }

    @Test
    fun powariTargetsThe36KulCommunityAcrossFourSeparateDistrictProfiles() {
        assertEquals("पोवारी / Powari (36 कुल परमार/पंवार समाज)", PawariLanguagePack.DISPLAY_NAME)
        assertEquals("powari-36-kul-panwar-balaghat-seoni-gondia-bhandara", PawariLanguagePack.DATASET_ID)
        val profiles = listOf(
            PawariDialectProfile.BALAGHAT_MP,
            PawariDialectProfile.SEONI_MP,
            PawariDialectProfile.GONDIA_MH,
            PawariDialectProfile.BHANDARA_MH
        )
        assertEquals(4, profiles.map { it.id }.distinct().size)
        profiles.forEach { profile ->
            val instructions = PawariLanguagePack.promptInstructions(profile)
            assertTrue(instructions.contains("36-kul Parmar"))
            assertTrue(instructions.contains(profile.displayName))
            assertTrue(instructions.contains("Balaghat and Seoni"))
            assertTrue(instructions.contains("Gondia and Bhandara"))
        }
        assertEquals("pwr", PawariLanguagePack.ISO_639_3)
        assertEquals("pav", PawariLanguagePack.LANGUAGE_ID)
    }
    @Test
    fun unsupportedAudioCapabilitiesAreNeverAdvertisedAsReady() {
        assertEquals(
            PawariLanguagePack.CapabilityState.NOT_AVAILABLE,
            PawariLanguagePack.currentCapability.offlineAudioRecognition
        )
        assertEquals(
            PawariLanguagePack.CapabilityState.NOT_AVAILABLE,
            PawariLanguagePack.currentCapability.speechSynthesis
        )
        assertEquals(
            PawariLanguagePack.CapabilityState.COMMUNITY_VALIDATION_REQUIRED,
            PawariLanguagePack.currentCapability.liveAudioRecognition
        )
        assertTrue(PawariLanguagePack.audioCapabilityNotice().contains("not currently installed/verified"))
    }

    @Test
    fun gyandeepBookCandidatesAreClearlySeparatedFromSpeakerVerifiedLanguage() {
        val instructions = PawariLanguagePack.promptInstructions(PawariDialectProfile.BALAGHAT_MP)
        assertTrue(instructions.contains("first edition 2011"))
        assertTrue(instructions.contains("not locality-verified or speaker-verified"))
        assertTrue(instructions.contains("do not generate fluent sentences from isolated glossary entries"))
        assertTrue(instructions.contains("book_listed_form"))
        assertTrue(instructions.contains("BOOK-SOURCED GRAMMAR SUMMARY"))
        assertTrue(instructions.contains(PawariGyandeepLexicon.GRAMMAR_SUMMARY))
        assertTrue(instructions.contains("pronoun"))
        assertTrue(instructions.contains(PawariGyandeepLexicon.GRAMMAR_SAMPLE))
        assertTrue(instructions.contains(PawariGyandeepLexicon.GRAMMAR_SAMPLE_HINDI))
    }
}
