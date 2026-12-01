package `in`.shraddha.ai.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousTaskPlannerTest {
    @Test fun plansKeepEveryExplicitStepAndChainDependencies() {
        val plan = AutonomousTaskPlanner.createPlan("open file then read document then send email", 100L)
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps[0].dependsOn.isEmpty())
        assertEquals(listOf(plan.steps[0].id), plan.steps[1].dependsOn)
        assertEquals(listOf(plan.steps[1].id), plan.steps[2].dependsOn)
        assertEquals(AutonomousTaskPlanner.StepState.READY, plan.steps[0].state)
        assertEquals(AutonomousTaskPlanner.StepState.PENDING, plan.steps[1].state)
        assertTrue(plan.steps[2].requiresApproval)
    }

    @Test fun rejectsMoreThanTwentyStepsInsteadOfSilentlyDroppingTail() {
        val instruction = (1..21).joinToString(" then ") { "step $it" }
        val error = runCatching { AutonomousTaskPlanner.createPlan(instruction, 101L) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("at most 20"))
    }

    @Test fun allowsMaximumTwentyExplicitSteps() {
        val instruction = (1..20).joinToString(" then ") { "step $it" }
        assertEquals(20, AutonomousTaskPlanner.createPlan(instruction, 102L).steps.size)
    }

    @Test fun consequentialStepNeedsItsOwnApprovalAndVerifiedEvidence() {
        var plan = AutonomousTaskPlanner.createPlan("send email", 103L)
        val step = plan.steps.single()
        assertEquals(AutonomousTaskPlanner.StepState.AWAITING_APPROVAL, step.state)
        val approved = AutonomousTaskPlanner.approveStep(plan, step.id, true)
        assertTrue(approved.accepted)
        plan = approved.plan
        val started = AutonomousTaskPlanner.startStep(plan, step.id)
        assertTrue(started.accepted)
        plan = started.plan
        assertFalse(AutonomousTaskPlanner.pause(plan).accepted)
        assertFalse(AutonomousTaskPlanner.recordResult(plan, step.id, true, null).accepted)
        val completed = AutonomousTaskPlanner.recordResult(plan, step.id, true, "provider receipt: msg-123")
        assertTrue(completed.accepted)
        assertEquals(AutonomousTaskPlanner.WorkflowState.COMPLETED, completed.plan.state)
    }

    @Test fun resumeRejectsUnknownInFlightOutcomeAndStaleRevision() {
        val plan = AutonomousTaskPlanner.createPlan("open file", 104L)
        val running = AutonomousTaskPlanner.startStep(plan, plan.steps.single().id).plan
        assertFalse(AutonomousTaskPlanner.resume(running, running.id, running.revision).accepted)
        assertFalse(AutonomousTaskPlanner.resume(plan, plan.id, plan.revision + 1).accepted)
    }
}
