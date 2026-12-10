package `in`.shraddha.ai.operator.website

import org.junit.Assert.*
import org.junit.Test

/**
 * Policy-level integration coverage for the final-submit safety chain.
 * This deliberately does not simulate or claim a successful AKKPS HTTP write.
 */
class AkkpsSubmitFlowPolicyIntegrationTest {
    private val values = listOf("Farmer Name" to "Ramesh", "Village" to "Rampur")

    @Test fun draftSaveNeverBecomesFinalSubmitEvenWhenValuesAreValid() {
        assertFalse(AkkpsSubmitTargetPolicy.isExplicitSubmitLabel("Save Draft"))
        assertFalse(AkkpsRunnerSubmitIntentPolicy.isExplicit("Fill farmer form; save draft"))
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, values))
    }

    @Test fun explicitSubmitRequiresAnExplicitTargetAndValidPayload() {
        assertTrue(AkkpsRunnerSubmitIntentPolicy.isExplicit("Fill farmer form; submit"))
        assertTrue(AkkpsSubmitTargetPolicy.isExplicitSubmitLabel("Submit Farmer"))
        assertTrue(AkkpsSubmitTargetPolicy.hasValidKeys(values.map { it.first }))
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, values))
    }

    @Test fun pendingVerificationBlocksSecondAttemptAfterAmbiguousNetworkResult() {
        val firstAttemptAllowed = AkkpsSubmitAttemptPolicy.canStart(false, values)
        assertTrue(firstAttemptAllowed)
        // A timeout/connection loss after sending is treated as unknown outcome,
        // so the caller must keep verification pending rather than auto-retry.
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(pendingVerification = true, expectedValues = values))
    }

    @Test fun manualReviewBlocksRetryUntilRecordListWasChecked() {
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(
            pendingVerification = false,
            expectedValues = values,
            manualReviewRequired = true
        ))
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(
            pendingVerification = false,
            expectedValues = values,
            manualReviewRequired = false
        ))
    }

    @Test fun duplicateNormalizedFieldKeysStopTheSubmitChain() {
        assertFalse(AkkpsSubmitTargetPolicy.hasValidKeys(listOf("Farmer Name", "farmer-name")))
    }

    @Test fun nonSubmitVoicePhraseCannotAuthorizeFinalWrite() {
        assertFalse(AkkpsRunnerSubmitIntentPolicy.isExplicit("Fill farmer details, submit later"))
        assertFalse(AkkpsRunnerSubmitIntentPolicy.isExplicit("Do not submit"))
    }
}
