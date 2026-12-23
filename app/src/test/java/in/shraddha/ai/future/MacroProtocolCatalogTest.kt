package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MacroProtocolCatalogTest {
    @Test fun createsPreviewOnlyPlanUsingAllowlistedActions() {
        val plan = MacroProtocolCatalog.create(
            "research_setup",
            "Research setup",
            listOf("open_app" to "Open selected app", "scroll_forward" to "Review next section")
        )
        assertEquals(2, plan.steps.size)
        assertEquals(MacroAction.OPEN_APP, plan.steps.first().action)
        assertEquals(WorkflowStatus.DRAFT, plan.toWorkflowSnapshot().status)
    }

    @Test fun everyStepRequiresFreshApprovalAndVerificationBeforeNextStep() {
        val engine = WorkflowEngine()
        val snapshot = MacroProtocolCatalog.create(
            "safe_macro",
            "Safe macro",
            listOf(
                "open_app" to "Open selected app",
                "scroll_forward" to "Review next section"
            )
        ).toWorkflowSnapshot()

        val firstApproval = engine.start(snapshot)
        assertEquals(0, firstApproval.currentStep)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, firstApproval.status)

        val firstRunning = engine.approve(firstApproval, true)
        assertEquals(WorkflowStatus.RUNNING, firstRunning.status)
        val firstVerifying = engine.markExecuted(firstRunning)
        assertEquals(WorkflowStatus.VERIFYING, firstVerifying.status)

        val secondApproval = engine.markVerified(firstVerifying, true)
        assertEquals(1, secondApproval.currentStep)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, secondApproval.status)

        val secondRunning = engine.approve(secondApproval, true)
        val secondVerifying = engine.markExecuted(secondRunning)
        val completed = engine.markVerified(secondVerifying, true)
        assertEquals(WorkflowStatus.COMPLETED, completed.status)
    }

    @Test fun sensitiveActionsRemainApprovalGated() {
        val snapshot = MacroProtocolCatalog.create(
            "typed_macro", "Typed macro", listOf("type_text" to "Enter reviewed text")
        ).toWorkflowSnapshot()
        assertEquals(Risk.SENSITIVE, snapshot.steps.single().risk)
        assertTrue(snapshot.steps.single().requiresApproval)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, WorkflowEngine().start(snapshot).status)
    }

    @Test fun rejectsShellDestructiveAndSystemControlActions() {
        listOf("shell", "run_command", "delete_file", "purge", "lock_screen", "set_power_plan").forEach { key ->
            try {
                MacroProtocolCatalog.create("unsafe", "Unsafe", listOf(key to "Unsafe step"))
                fail("Action must not be allowlisted: $key")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun rejectsInvalidIdsTitlesAndOversizedPlans() {
        val invalid = listOf(
            { MacroProtocolCatalog.create("bad/id", "Title", listOf("back" to "Back")) },
            { MacroProtocolCatalog.create("valid", " ", listOf("back" to "Back")) },
            { MacroProtocolCatalog.create("valid", "Title", emptyList()) },
            { MacroProtocolCatalog.create("valid", "Title", (1..25).map { "back" to "Step $it" }) }
        )
        invalid.forEach { attempt ->
            try {
                attempt()
                fail("Invalid protocol must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
