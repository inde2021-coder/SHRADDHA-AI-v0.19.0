package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalOpenAppIntentPolicyTest {
    @Test fun appMentionWithoutLaunchVerbIsNotAuthorization() {
        assertFalse(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Tell me about Instagram"))
        assertFalse(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Instagram par kya hai?"))
    }

    @Test fun explicitEnglishLaunchVerbsAreAccepted() {
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Open Instagram"))
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Please launch WhatsApp"))
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Start Maps"))
    }

    @Test fun explicitHindiLaunchPhrasesAreAccepted() {
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Instagram खोलो"))
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("WhatsApp चालू करो"))
        assertTrue(UniversalOpenAppIntentPolicy.isExplicitlyRequested("Maps ओपन करो"))
    }

    @Test fun blankOrOversizedCommandsAreRejected() {
        assertFalse(UniversalOpenAppIntentPolicy.isExplicitlyRequested("  "))
        assertFalse(UniversalOpenAppIntentPolicy.isExplicitlyRequested("open " + "x".repeat(3_001)))
    }
}
