package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class AdultModeCommandPolicyTest {
    @Test fun modeRequiresExplicitVoiceOnAndAgeConfirmation() {
        val policy = AdultModeCommandPolicy()
        assertEquals(AdultModeCommandPolicy.Event.NONE, policy.accept("hello"))
        assertEquals(AdultModeCommandPolicy.Event.AGE_CONFIRMATION_REQUIRED, policy.accept("Adult Mode On"))
        assertEquals(AdultModeCommandPolicy.State.AWAITING_AGE_CONFIRMATION, policy.state)
        assertEquals(AdultModeCommandPolicy.Event.ENABLED, policy.accept("I am 18 or older"))
        assertEquals(AdultModeCommandPolicy.State.ON, policy.state)
    }

    @Test fun offCommandDisablesAndResetReturnsToOff() {
        val policy = AdultModeCommandPolicy()
        policy.accept("adult mode on")
        policy.accept("I am 18+")
        assertEquals(AdultModeCommandPolicy.Event.DISABLED, policy.accept("Adult Mode Off"))
        assertEquals(AdultModeCommandPolicy.State.OFF, policy.state)
        policy.accept("adult mode on")
        policy.reset()
        assertEquals(AdultModeCommandPolicy.State.OFF, policy.state)
    }

    @Test fun spokenHindiAgePromptIsAcceptedAfterExplicitOn() {
        val policy = AdultModeCommandPolicy()
        policy.accept("एडल्ट मोड चालू")
        assertEquals(AdultModeCommandPolicy.Event.ENABLED, policy.accept("मेरी उम्र कम से कम 18 वर्ष है"))
    }

    @Test fun ageConfirmationWithoutOnDoesNotEnable() {
        val policy = AdultModeCommandPolicy()
        assertEquals(AdultModeCommandPolicy.Event.NONE, policy.accept("I am 18 or older"))
        assertEquals(AdultModeCommandPolicy.State.OFF, policy.state)
    }

    @Test fun modeOnIsNotActivatedByPartialMention() {
        val policy = AdultModeCommandPolicy()
        assertEquals(AdultModeCommandPolicy.Event.NONE, policy.accept("please explain adult mode on"))
        assertEquals(AdultModeCommandPolicy.State.OFF, policy.state)
    }

    @Test fun hindiVoiceCommandsAreRecognized() {
        val policy = AdultModeCommandPolicy()
        assertEquals(AdultModeCommandPolicy.Event.AGE_CONFIRMATION_REQUIRED, policy.accept("एडल्ट मोड चालू"))
        assertEquals(AdultModeCommandPolicy.Event.ENABLED, policy.accept("मेरी उम्र कम से कम 18 वर्ष है"))
        assertEquals(AdultModeCommandPolicy.Event.DISABLED, policy.accept("एडल्ट मोड बंद"))
    }
}
