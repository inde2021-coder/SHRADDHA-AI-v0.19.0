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
    fun acceptsBoundedSafeJournalIdentityAndPostcondition() {
        val step = OperatorStep(
            action = OperatorActionType.CLICK_TEXT,
            expectedVisibleText = "Message sent"
        )
        assertTrue(OperatorActionJournalInputPolicy.isValid("workflow-1", "step-1", step))
        assertFalse(OperatorActionJournalInputPolicy.isValid("workflow-1\\u202E", "step-1", step))
        assertFalse(OperatorActionJournalInputPolicy.isValid("workflow-1", "step-1\\u0000", step))
    }
}
