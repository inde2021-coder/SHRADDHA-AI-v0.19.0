package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Test

class OperatorActionRecoveryPolicyTest {
    private fun assess(
        expectedPackage: String = "com.example.target",
        beforeFingerprint: String = "a".repeat(64),
        expectedText: String = "Message sent",
        expectedAbsentBefore: Boolean = true,
        currentPackage: String = "com.example.target",
        currentFingerprint: String = "b".repeat(64),
        visibleText: List<String> = listOf("Message sent successfully")
    ) = OperatorActionJournal.assess(
        expectedPackage = expectedPackage,
        beforeFingerprint = beforeFingerprint,
        expectedText = expectedText,
        expectedTextAbsentBefore = expectedAbsentBefore,
        currentPackage = currentPackage,
        currentFingerprint = currentFingerprint,
        visibleText = visibleText
    )

    @Test fun newlyVisiblePostconditionOnChangedScreenCanVerifyCompletion() {
        assertEquals(OperatorActionJournal.Recovery.VERIFIED_COMPLETE, assess())
    }

    @Test fun unchangedScreenNeverVerifiesCompletion() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess(beforeFingerprint = "a".repeat(64), currentFingerprint = "a".repeat(64))
        )
    }

    @Test fun missingPostconditionRequiresHumanReview() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess(visibleText = listOf("Compose", "Send"))
        )
    }

    @Test fun postconditionAlreadyVisibleBeforeActionIsNotProof() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess(expectedText = "Saved", expectedAbsentBefore = false, visibleText = listOf("Saved"))
        )
    }

    @Test fun changedScreenInDifferentAppRequiresHumanReview() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess(currentPackage = "com.example.other")
        )
    }

    @Test fun emptyPostconditionNeverAuthorizesResume() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess(expectedText = "", visibleText = listOf("Anything"))
        )
    }
}
