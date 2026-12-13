package `in`.shraddha.ai.operator.website

import org.junit.Assert.*
import org.junit.Test

class AkkpsSubmitAttemptPolicyTest {
    @Test fun rejectsSecondSubmitWhileVerificationIsPending() {
        val values = listOf("Farmer Name" to "Ramesh")
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(true, values))
    }

    @Test fun acceptsOneWellFormedAttempt() {
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, listOf("Farmer Name" to "Ramesh")))
    }

    @Test fun rejectsEmptyOversizedOrMalformedPayloads() {
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, emptyList()))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, (1..101).map { "f$it" to "v" }))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, listOf(" " to "v")))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, listOf("x".repeat(161) to "v")))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, listOf("key" to "v".repeat(1_001))))
    }
    @Test fun rejectsRetryUntilOperatorAcknowledgesRecordListReview() {
        val values = listOf("Farmer Name" to "Ramesh")
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, values, manualReviewRequired = true))
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, values, manualReviewRequired = false))
    }

    @Test fun acceptsDocumentedUpperBoundsButRejectsOneBeyond() {
        val maxValues = (1..100).map { "field-$it" to "v".repeat(1_000) }
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, maxValues))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, maxValues + ("overflow" to "v")))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, listOf("k" to "v".repeat(1_001))))
        assertTrue(AkkpsSubmitAttemptPolicy.canStart(false, listOf("k".repeat(160) to "v")))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, listOf("k".repeat(161) to "v")))
    }

    @Test fun pendingVerificationAndManualReviewBothFailClosed() {
        val values = listOf("Plot ID" to "P-17")
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(true, values, manualReviewRequired = true))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(true, values, manualReviewRequired = false))
        assertFalse(AkkpsSubmitAttemptPolicy.canStart(false, values, manualReviewRequired = true))
    }

}
