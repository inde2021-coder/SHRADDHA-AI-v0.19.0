package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Test

class InterruptedStepRecoveryTest {
    @Test fun visiblePostconditionMarksInterruptedStepVerified() {
        assertEquals(
            InterruptedStepRecovery.Decision.VERIFIED_COMPLETE,
            InterruptedStepRecovery.assess(
                expectedText = "Message sent",
                visibleText = listOf("Inbox", "Message sent successfully"),
                beforeScreenFingerprint = "a".repeat(64),
                currentScreenFingerprint = "b".repeat(64),
                expectedTextAbsentBefore = true
            )
        )
    }

    @Test fun missingPostconditionNeverAuthorizesAutomaticReplay() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                expectedText = "Message sent",
                visibleText = listOf("Compose", "Send"),
                beforeScreenFingerprint = "a".repeat(64),
                currentScreenFingerprint = "b".repeat(64),
                expectedTextAbsentBefore = true
            )
        )
    }

    @Test fun emptyPostconditionIsAlwaysAmbiguous() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess("", listOf("Some screen changed"), "a".repeat(64), "b".repeat(64), true)
        )
    }

    @Test fun matchingIsCaseInsensitive() {
        assertEquals(
            InterruptedStepRecovery.Decision.VERIFIED_COMPLETE,
            InterruptedStepRecovery.assess("Order Confirmed", listOf("order confirmed"), "a".repeat(64), "b".repeat(64), true)
        )
    }
    @Test fun unchangedScreenCannotProveAnInterruptedActionCompleted() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Saved",
                listOf("Saved"),
                "a".repeat(64),
                "a".repeat(64),
                true
            )
        )
    }

    @Test fun postconditionAlreadyVisibleBeforeActionIsNotProof() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Saved",
                listOf("Saved"),
                "a".repeat(64),
                "b".repeat(64),
                false
            )
        )
    }

}
