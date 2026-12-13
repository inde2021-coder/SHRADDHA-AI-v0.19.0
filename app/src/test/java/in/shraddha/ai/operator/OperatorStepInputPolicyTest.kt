package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatorStepInputPolicyTest {
    @Test
    fun privacyEmergencyStopCancelsRegisteredOperatorSessions() {
        val engine = OperatorEngine(emit = {})
        assertFalse(engine.isCancelled())

        OperatorEngine.emergencyStopAll()

        assertTrue(engine.isCancelled())
    }

    @Test
    fun rejectsHiddenControlsInEveryPlannerEvidenceField() {
        val base = OperatorStep(action = OperatorActionType.CLICK_TEXT)
        val invalid = listOf(
            base.copy(target = "Send\u202E"),
            base.copy(value = "message\u0085body"),
            base.copy(expectedVisibleText = "Sent\u200F"),
            base.copy(expectedMessageText = "hello\u202Eworld"),
            base.copy(requiredContextText = "recipient\u0000")
        )
        invalid.forEach { assertFalse(OperatorStepInputPolicy.isValid(it)) }
    }

    @Test
    fun preservesOrdinaryMultilineMessageEvidenceAndEnforcesBounds() {
        assertTrue(
            OperatorStepInputPolicy.isValid(
                OperatorStep(
                    action = OperatorActionType.CLICK_TEXT,
                    expectedMessageText = "Hello\\nHow are you?\\nThanks"
                )
            )
        )
        assertFalse(
            OperatorStepInputPolicy.isValid(
                OperatorStep(action = OperatorActionType.TYPE_TEXT, value = "x".repeat(2001))
            )
        )
    }
}
