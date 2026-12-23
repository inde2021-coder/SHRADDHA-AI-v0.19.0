package `in`.shraddha.ai.future

import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.operator.AndroidAccessibilityCommandAdapter
import `in`.shraddha.ai.operator.OperatorEngine
import `in`.shraddha.ai.operator.OperatorEvent
import `in`.shraddha.ai.operator.ScreenSnapshot
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry
import android.os.Looper

/**
 * Android host for the approval-gated macro coordinator.
 *
 * The host captures a redacted Accessibility snapshot before dispatch and a second
 * snapshot after the adapter returns. The coordinator still requires a changed screen,
 * a previously absent expected label, and that label in the fresh snapshot.
 *
 * This class does not create approvals: the caller must explicitly call approveCurrentStep
 * for every step. It must be invoked from a worker thread because OperatorEngine performs
 * bounded UI observation and waits for accessibility transitions.
 */
class AndroidMacroProtocolHost(
    onOperatorEvent: (OperatorEvent) -> Unit
) {
    private val operatorEngine = OperatorEngine(emit = onOperatorEvent)
    private val adapters = UniversalCommandAdapterRegistry().apply {
        register(AndroidAccessibilityCommandAdapter(operatorEngine))
    }
    private val executor = MacroProtocolExecutor(adapters)

    fun start(plan: MacroProtocolPlan): WorkflowSnapshot = executor.start(plan)

    fun approveCurrentStep(accepted: Boolean): WorkflowSnapshot =
        executor.approveCurrentStep(accepted)

    fun resume(): WorkflowSnapshot = executor.resume()

    /**
     * Dispatches one freshly approved step, then verifies it against a new redacted
     * Accessibility snapshot. Any unavailable/truncated snapshot fails closed.
     */
    @Synchronized
    fun executeAndVerifyApprovedStep(): WorkflowSnapshot {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "Macro execution must run on a worker thread; the Android main thread must remain responsive"
        }
        check(executor.current().status == WorkflowStatus.RUNNING) {
            "A fresh approval is required before capturing and dispatching a macro step"
        }
        val before = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return failBeforeDispatch("Android Accessibility screen snapshot unavailable")
        val dispatch = executor.executeApprovedStep()
        if (dispatch.status != WorkflowStatus.VERIFYING) return dispatch

        val after = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return verifyOrReturnIfCancelled(unavailableEvidence())

        val command = executor.currentCommandForHost()
            ?: return verifyOrReturnIfCancelled(unavailableEvidence())
        val evidence = MacroProtocolScreenEvidence.fromSnapshots(
            before = before,
            after = after,
            expectedVisibleText = command.expectedVisibleText
        ) ?: return executor.verifyCurrentStep(unavailableEvidence())
        return verifyOrReturnIfCancelled(evidence)
    }

    fun cancel(): WorkflowSnapshot {
        // Signal an in-flight adapter first so its cooperative wait can stop. Then
        // reconcile with the workflow state: cancellation is idempotent and must not
        // throw if the worker reached a terminal state while the signal was delivered.
        operatorEngine.cancel()
        val current = executor.current()
        if (current.status in setOf(
                WorkflowStatus.COMPLETED,
                WorkflowStatus.FAILED,
                WorkflowStatus.CANCELLED
            )) return current
        return runCatching { executor.cancel() }.getOrElse {
            val latest = executor.current()
            if (latest.status in setOf(
                    WorkflowStatus.COMPLETED,
                    WorkflowStatus.FAILED,
                    WorkflowStatus.CANCELLED
                )) latest else throw it
        }
    }

    private fun verifyOrReturnIfCancelled(
        evidence: MacroProtocolVerificationEvidence
    ): WorkflowSnapshot {
        val current = executor.current()
        if (current.status == WorkflowStatus.CANCELLED) return current
        return runCatching { executor.verifyCurrentStep(evidence) }.getOrElse { error ->
            val latest = executor.current()
            if (latest.status == WorkflowStatus.CANCELLED) latest else throw error
        }
    }

    fun current(): WorkflowSnapshot = executor.current()

    private fun failBeforeDispatch(reason: String): WorkflowSnapshot {
        // No action has been sent. A missing pre-dispatch snapshot cannot be repaired
        // by guessing; mark the active workflow failed without invoking an adapter.
        return executor.failBeforeDispatch(reason)
    }

    private fun unavailableEvidence() = MacroProtocolVerificationEvidence(
        beforeFingerprint = "",
        currentFingerprint = "",
        expectedTextAbsentBefore = false,
        visibleText = emptyList(),
        capturedAtElapsedNanos = System.nanoTime()
    )

}