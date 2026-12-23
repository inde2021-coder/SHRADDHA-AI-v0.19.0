package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.UniversalCommandAdapter
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry
import `in`.shraddha.ai.operator.UniversalCommandPlatform
import org.junit.Assert.assertEquals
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
                    expectedVisibleText = if (action == OperatorActionType.OPEN_APP) "Notepad opened" else "Continue complete",
                    preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
                )
            }
        )

    private fun registry(adapter: FakeAdapter): UniversalCommandAdapterRegistry =
        UniversalCommandAdapterRegistry().also { it.register(adapter) }

    private fun evidence(
        text: String = "Notepad opened",
        capturedAt: Long = System.nanoTime() / 1_000_000L,
        before: String = "screen-before",
        after: String = "screen-after",
        absentBefore: Boolean = true
    ) = MacroProtocolVerificationEvidence(
        beforeFingerprint = before,
        currentFingerprint = after,
        expectedTextAbsentBefore = absentBefore,
        visibleText = listOf(text),
        capturedAtElapsedMs = capturedAt
    )

    @Test fun dispatchIsBlockedUntilFreshApproval() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        try {
            executor.executeApprovedStep()
            fail("Unapproved macro step must not dispatch")
        } catch (_: IllegalStateException) { }
        assertEquals(0, adapter.calls)
    }

    @Test fun declinedApprovalDoesNotDispatchAndResumeNeedsNewApproval() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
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
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        val failed = executor.executeApprovedStep()
        assertEquals(WorkflowStatus.FAILED, failed.status)
        assertEquals(1, adapter.calls)
        assertEquals(WorkflowStatus.FAILED, executor.current().status)
    }

    @Test fun adapterSuccessStillRequiresIndependentFreshScreenEvidence() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        val verifying = executor.executeApprovedStep()
        assertEquals(WorkflowStatus.VERIFYING, verifying.status)
        val failed = executor.verifyCurrentStep(evidence(text = "Unrelated content"))
        assertEquals(WorkflowStatus.FAILED, failed.status)
        assertEquals(1, adapter.calls)
    }

    @Test fun verifiedStepAdvancesOnlyToAnotherApprovalGate() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT))
        executor.approveCurrentStep(true)
        assertEquals(WorkflowStatus.VERIFYING, executor.executeApprovedStep().status)
        val next = executor.verifyCurrentStep(evidence())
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
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()
        assertEquals(WorkflowStatus.COMPLETED, executor.verifyCurrentStep(evidence()).status)
        assertEquals(WorkflowStatus.COMPLETED, executor.current().status)
    }

    @Test fun staleOrUnchangedEvidenceFailsClosed() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()
        val stale = evidence(capturedAt = 0L)
        assertEquals(WorkflowStatus.FAILED, executor.verifyCurrentStep(stale).status)

        val second = MacroProtocolExecutor(registry(FakeAdapter(setOf(OperatorActionType.OPEN_APP))))
        second.start(plan(OperatorActionType.OPEN_APP))
        second.approveCurrentStep(true)
        second.executeApprovedStep()
        assertEquals(
            WorkflowStatus.FAILED,
            second.verifyCurrentStep(evidence(before = "same", after = "same")).status
        )
    }

    @Test fun cancellationPreventsLaterDispatch() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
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
        val executor = MacroProtocolExecutor(registry(adapter))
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
        val executor = MacroProtocolExecutor(registry(adapter))
        try {
            executor.start(macro)
            fail("Macro must select an explicit platform")
        } catch (_: IllegalArgumentException) { }
        assertEquals(0, adapter.calls)
    }

    @Test fun callerCannotMutateValidatedCommandAfterStart() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val original = OperatorStep(
            action = OperatorActionType.OPEN_APP,
            target = "Notepad",
            expectedVisibleText = "Notepad opened",
            preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        )
        val mutableSteps = mutableListOf(
            MacroProtocolStep("step_1", MacroAction.OPEN_APP, "Open app", original)
        )
        val mutablePlan = MacroProtocolPlan("frozen_plan", "Frozen plan", mutableSteps)
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(mutablePlan)

        mutableSteps[0] = mutableSteps[0].copy(
            command = original.copy(target = "Unreviewed app")
        )
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()

        assertEquals("Notepad", adapter.lastTarget)
        assertEquals(1, adapter.calls)
    }

    @Test fun preexistingExpectedTextCannotVerifyMacroStep() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()
        val preexisting = evidence(absentBefore = false)
        assertEquals(WorkflowStatus.FAILED, executor.verifyCurrentStep(preexisting).status)
    }

    @Test fun oversizedVerificationEvidenceFailsClosed() {
        val adapter = FakeAdapter(setOf(OperatorActionType.OPEN_APP))
        val executor = MacroProtocolExecutor(registry(adapter))
        executor.start(plan(OperatorActionType.OPEN_APP))
        executor.approveCurrentStep(true)
        executor.executeApprovedStep()
        val oversized = evidence().copy(visibleText = listOf("x".repeat(2_001)))
        assertEquals(WorkflowStatus.FAILED, executor.verifyCurrentStep(oversized).status)
    }
}
