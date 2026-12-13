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
            assertTrue(PawariLanguagePack.promptInstructions(profile).contains("36-kul Parmar"))
            assertTrue(PawariLanguagePack.promptInstructions(profile).contains(profile.displayName))
        }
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
}
