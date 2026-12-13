package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatorActionJournalInputPolicyTest {
    @Test
    fun rejectsOversizedJournalPostconditionInsteadOfTruncatingEvidence() {
        val step = OperatorStep(
            action = OperatorActionType.CLICK_TEXT,
            expectedVisibleText = "x".repeat(161)
        )
        assertFalse(OperatorActionJournalInputPolicy.isValid("workflow-1", "step-1", step))
    }

    @Test
    fun allowsRestartOnlyAfterVerifiedCompletionOrManualNoExecution() {
        assertTrue(OperatorActionJournalInputPolicy.canBeginFromExistingState(null))
        listOf("VERIFIED", "RECOVERED_VERIFIED", "MANUALLY_VERIFIED", "MANUALLY_NOT_EXECUTED")
            .forEach { assertTrue(OperatorActionJournalInputPolicy.canBeginFromExistingState(it)) }
        listOf("EXECUTING", "FAILED", "MANUALLY_REVIEW_REQUIRED", "UNKNOWN")
            .forEach { assertFalse(OperatorActionJournalInputPolicy.canBeginFromExistingState(it)) }
    }

    @Test
    fun acceptsBoundedSafeJournalIdentityAndPostcondition() {
        val step = OperatorStep(
            action = OperatorActionType.CLICK_TEXT,
            expectedVisibleText = "Message sent"
        )
        assertTrue(OperatorActionJournalInputPolicy.isValid("workflow-1", "step-1", step))
        assertFalse(OperatorActionJournalInputPolicy.isValid("workflow-1\u202E", "step-1", step))
        assertFalse(OperatorActionJournalInputPolicy.isValid("workflow-1", "step-1\u0000", step))
    }
}
