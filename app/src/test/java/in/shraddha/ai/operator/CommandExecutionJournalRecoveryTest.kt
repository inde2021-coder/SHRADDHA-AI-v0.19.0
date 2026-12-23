package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandExecutionJournalRecoveryTest {
    private fun plan(
        id: String,
        createdAt: Long,
        stepId: String = "open_app",
        capability: String = "u_original",
        state: CommandStepState = CommandStepState.FAILED
    ) = CommandTaskPlan(
        id = id,
        commandFingerprint = "a".repeat(64),
        createdAt = createdAt,
        steps = listOf(
            CommandTaskStep(
                id = stepId,
                capability = capability,
                action = "open_app",
                state = state,
                attempt = 1
            )
        )
    )

    @Test fun newestRecoveryPlanWinsWhenCapabilityIsReused() {
        val original = plan("original", 100L)
        val retry = plan("retry", 200L, state = CommandStepState.PENDING)

        assertEquals(
            "retry",
            selectLatestRecoveryPlan(listOf(original, retry), "u_original", setOf("open_app"))?.id
        )
    }

    @Test fun unrelatedActionIdsDoNotMatchRecoveryPlan() {
        val original = plan("original", 100L)
        assertNull(
            selectLatestRecoveryPlan(listOf(original), "u_original", setOf("click_text"))
        )
    }

    @Test fun newestTerminalPlanDoesNotFallBackToStaleUnfinishedPlan() {
        val oldUncertain = plan("old", 100L, state = CommandStepState.UNCERTAIN)
        val newestComplete = plan("new", 200L, state = CommandStepState.SUCCEEDED)

        assertEquals(
            "new",
            selectLatestRecoveryPlan(listOf(oldUncertain, newestComplete), "u_original", setOf("open_app"))?.id
        )
    }

    @Test fun differentCapabilitiesNeverShareRecoveryLookup() {
        val other = plan("other", 200L, capability = "u_other")

        assertNull(
            selectLatestRecoveryPlan(listOf(other), "u_original", setOf("open_app"))
        )
    }
}
