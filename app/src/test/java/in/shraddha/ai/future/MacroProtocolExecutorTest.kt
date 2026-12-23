package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.UniversalCommandAdapter
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry
import `in`.shraddha.ai.operator.UniversalCommandPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MacroProtocolExecutorTest {
    private class FakeAdapter(
        override val supportedActions: Set<OperatorActionType>,
        private val result: Boolean = true
    ) : UniversalCommandAdapter {
        override val id = "android_macro_test"
        override val platform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        var calls = 0
        var lastTarget: String? = null
        override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
            calls++
            lastTarget = step.target
            assertTrue("Adapter must receive the approval flag", confirmed)
            return result
        }
    }

    private fun plan(vararg actions: OperatorActionType): MacroProtocolPlan =
        MacroProtocolCatalog.createTyped(
            "executor_test",
            "Executor test",
            actions.map { action ->
                OperatorStep(
                    action = action,
                    target = if (action == OperatorActionType.OPEN_APP) "Notepad" else "Continue",
                    value = if (action == OperatorActionType.TYPE_TEXT) "Reviewed text" else "",
                    preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
                )
            }
        )

    private fun registry(adapter: FakeAdapter): UniversalCommandAdapterRegistry =
        UniversalCommandAdapterRegistry().also { it.register(adapter) }

    @Test fun dispatchIsBlockedUntilFreshApproval() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP))
        try {
            executor.executeApprovedStep()
            fail("Unapproved macro step must not dispatch")
        } catch (_: IllegalStateException) { }
        assertEquals(0, adapter.calls)
    }

    @Test fun declinedApprovalDoesNotDispatchAndResumeNeedsNewApproval() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        val waiting = executor.start(plan(OperatorActionType.OPEN_APP))
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, waiting.status)
        assertEquals(WorkflowStatus.PAUSED, executor.approveCurrentStep(false).status)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, executor.resume().status)
        try {
            executor.executeApprovedStep()
            fail("Resume must not reuse the declined approval")
        } catch (_: IllegalStateException) { }
        assertEquals(0, adapter.calls)
    }

    @Test fun adapterFailureStopsWithoutRetry() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP), result = false)
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        val failed = executor.executeApprovedStep()
        assertEquals(WorkflowStatus.FAILED, failed.status)
        assertEquals(1, adapter.calls)
        assertEquals(WorkflowStatus.FAILED, executor.current().status)
    }

    @Test fun adapterSuccessStillRequiresIndependentVerification() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        var verificationCalls = 0
        val executor = MacroProtocolExecutor(registry(adapter)) {
            verificationCalls++
            false
        }
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        val verifying = executor.executeApprovedStep()
        assertEquals(WorkflowStatus.VERIFYING, verifying.status)
        assertEquals(0, verificationCalls)
        val failed = executor.verifyCurrentStep()
        assertEquals(WorkflowStatus.FAILED, failed.status)
        assertEquals(1, verificationCalls)
        assertEquals(1, adapter.calls)
    }

    @Test fun verifiedStepAdvancesOnlyToAnotherApprovalGate() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT))
        executor.approveCurrentStep(true)
        assertEquals(WorkflowStatus.VERIFYING, executor.executeApprovedStep().status)
        val next = executor.verifyCurrentStep()
        assertEquals(1, next.currentStep)
        assertEquals(WorkflowStatus.WAITING_FOR_APPROVAL, next.status)
        assertEquals(1, adapter.calls)
        try {
            executor.executeApprovedStep()
            fail("Second step must not run on first step's approval")
        } catch (_: IllegalStateException) { }
        assertEquals(1, adapter.calls)
    }

    @Test fun successfulVerificationCompletesSingleStep() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()
        assertEquals(WorkflowStatus.COMPLETED, executor.verifyCurrentStep().status)
        assertTrue(executor.current().status == WorkflowStatus.COMPLETED)
    }

    @Test fun cancellationPreventsLaterDispatch() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP))
        assertEquals(WorkflowStatus.CANCELLED, executor.cancel().status)
        try {
            executor.executeApprovedStep()
            fail("Cancelled workflow must not dispatch")
        } catch (_: IllegalStateException) { }
        assertEquals(0, adapter.calls)
    }

    @Test fun missingAdapterFailsClosedAfterApproval() {
        val adapter = FakeAdapter(setOf(OperatorActionType.CLICK_TEXT))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        val failed = executor.executeApprovedStep()
        assertEquals(WorkflowStatus.FAILED, failed.status)
        assertEquals(0, adapter.calls)
    }

    @Test fun startRejectsCommandsWithoutExplicitPlatform() {
        val command = OperatorStep(action = OperatorActionType.OPEN_APP, target = "Notepad")
        val macro = MacroProtocolCatalog.createTyped("no_platform", "No platform", listOf(command))
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter)) { true }
        try {
            executor.start(macro)
            fail("Macro must select an explicit platform")
        } catch (_: IllegalArgumentException) { }
        assertEquals(0, adapter.calls)
    }
}
