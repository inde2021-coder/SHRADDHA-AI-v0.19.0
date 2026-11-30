package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentSelfCorrectionEngineTest {
    @Test
    fun approvalRequiredCommunicationCannotBeClaimedCompleteWithoutEvidence() {
        val analysis = IndependentReasoningEngine.analyze("Send a message to Alice")
        assertEqualsDecision(IndependentDecision.REQUIRE_APPROVAL, analysis.decision)
        val review = IndependentSelfCorrectionEngine.review(analysis, "Message sent successfully.")
        assertTrue(review.issues.any { it.contains("consequential external action") })
        val evidenced = IndependentSelfCorrectionEngine.review(
            analysis, "Message sent successfully.", hasFreshExternalEvidence = true
        )
        assertFalse(evidenced.issues.any { it.contains("consequential external action") })
    }

    @Test
    fun testSuccessClaimsRequireFreshTestEvidenceEvenWhenTestingWasNotDeferred() {
        val analysis = IndependentReasoningEngine.analyze("Build the project and run unit tests")
        val review = IndependentSelfCorrectionEngine.review(analysis, "All tests passed and build passed.")
        assertTrue(review.issues.any { it.contains("fresh test-run evidence") })
        val evidenced = IndependentSelfCorrectionEngine.review(
            analysis, "All tests passed and build passed.", hasFreshTestEvidence = true
        )
        assertFalse(evidenced.issues.any { it.contains("fresh test-run evidence") })
    }

    private fun assertEqualsDecision(expected: IndependentDecision, actual: IndependentDecision) {
        org.junit.Assert.assertEquals(expected, actual)
    }
}
