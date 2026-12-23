package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorStepInputPolicy
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry
import `in`.shraddha.ai.operator.learning.WorkflowStepResultVerification

/**
 * Independent evidence captured from the live UI after the adapter has returned.
 * Fingerprints must be generated from the before/after screen snapshots; timestamps use
 * System.nanoTime() (monotonic nanoseconds), not wall-clock time.
 */
data class MacroProtocolVerificationEvidence(
    val beforeFingerprint: String,
    val currentFingerprint: String,
    val expectedTextAbsentBefore: Boolean,
    val visibleText: Collection<String>,
    val capturedAtElapsedNanos: Long
)

/**
 * Approval-gated bridge between a typed macro plan and registered platform adapters.
 *
 * This class dispatches at most one step per approval. Adapter success is not treated as
 * independent postcondition verification: the host must call verifyCurrentStep with fresh
 * evidence before the workflow can advance. All public transitions are serialized.
 */
class MacroProtocolExecutor(
    private val adapters: UniversalCommandAdapterRegistry
) {
    private val engine = WorkflowEngine()
    private var plan: MacroProtocolPlan? = null
    private var snapshot: WorkflowSnapshot? = null
    private var dispatchCompletedAtElapsedNanos: Long? = null

    @Synchronized
    fun start(macro: MacroProtocolPlan): WorkflowSnapshot {
        require(snapshot == null) { "A macro executor instance can run only one plan" }
        require(macro.steps.isNotEmpty()) { "Macro plan is empty" }
        macro.steps.forEachIndexed { index, step ->
            val command = step.command
                ?: throw IllegalArgumentException("Step ${index + 1} has no typed command")
            require(OperatorStepInputPolicy.isValid(command)) {
                "Step ${index + 1} contains invalid command input"
            }
            require(command.preferredPlatform != null) {
                "Step ${index + 1} must select an explicit execution platform"
            }
            val expectedAction = when (step.action) {
                MacroAction.OPEN_APP -> `in`.shraddha.ai.operator.OperatorActionType.OPEN_APP
                MacroAction.BACK -> `in`.shraddha.ai.operator.OperatorActionType.BACK
                MacroAction.SCROLL_FORWARD -> `in`.shraddha.ai.operator.OperatorActionType.SCROLL_FORWARD
                MacroAction.SCROLL_BACKWARD -> `in`.shraddha.ai.operator.OperatorActionType.SCROLL_BACKWARD
                MacroAction.CLICK_TEXT -> `in`.shraddha.ai.operator.OperatorActionType.CLICK_TEXT
                MacroAction.TYPE_TEXT -> `in`.shraddha.ai.operator.OperatorActionType.TYPE_TEXT
            }
            require(command.action == expectedAction) {
                "Step ${index + 1} action does not match its typed command"
            }
        }
        // Freeze the caller-owned list before retaining it; mutable list aliases must not
        // be able to swap a command after validation or after the user approves a step.
        val frozenPlan = macro.copy(steps = macro.steps.map { step ->
            step.copy(command = step.command?.copy())
        })
        plan = frozenPlan
        val started = engine.start(frozenPlan.toWorkflowSnapshot())
        snapshot = started
        return started
    }

    /** A decline pauses without dispatch. A later resume enters a fresh approval gate. */
    @Synchronized
    fun approveCurrentStep(accepted: Boolean): WorkflowSnapshot {
        val current = requireSnapshot()
        val updated = engine.approve(current, accepted)
        snapshot = updated
        return updated
    }

    /** Resume a declined/paused step; WorkflowEngine re-enters its fresh approval gate. */
    @Synchronized
    fun resume(): WorkflowSnapshot {
        val current = requireSnapshot()
        snapshot = engine.resume(current)
        return snapshot!!
    }

    /** Dispatch exactly the currently approved step. Calling twice cannot replay the action. */
    @Synchronized
    fun executeApprovedStep(): WorkflowSnapshot {
        val current = requireSnapshot()
        check(current.status == WorkflowStatus.RUNNING) {
            "A fresh approval is required before dispatch"
        }
        val macro = requireNotNull(plan)
        val step = macro.steps[current.currentStep]
        val command = requireNotNull(step.command)
        val result = adapters.executeDetailed(command, confirmed = true)
        if (!result.succeeded) {
            snapshot = engine.markFailed(current, result.reason)
            return snapshot!!
        }
        dispatchCompletedAtElapsedNanos = System.nanoTime()
        snapshot = engine.markExecuted(current)
        return snapshot!!
    }

    /** Independent host evidence must be newer than dispatch and satisfy the shared verifier. */
    @Synchronized
    fun verifyCurrentStep(evidence: MacroProtocolVerificationEvidence): WorkflowSnapshot {
        val current = requireSnapshot()
        check(current.status == WorkflowStatus.VERIFYING) {
            "No dispatched step is awaiting verification"
        }
        val step = requireNotNull(plan).steps[current.currentStep]
        val command = requireNotNull(step.command)
        val dispatchedAt = checkNotNull(dispatchCompletedAtElapsedNanos)
        // Bound externally supplied evidence before scanning it. Snapshot text is
        // transient and must not be written to logs or persisted by this coordinator.
        val boundedEvidence = evidence.beforeFingerprint.length <= 8_192 &&
            evidence.currentFingerprint.length <= 8_192 &&
            evidence.visibleText.size <= 500 &&
            evidence.visibleText.all { it.length <= 2_000 }
        val nowElapsedNanos = System.nanoTime()
        val fresh = evidence.capturedAtElapsedNanos > dispatchedAt &&
            evidence.capturedAtElapsedNanos <= nowElapsedNanos
        val verified = boundedEvidence && fresh && WorkflowStepResultVerification.assess(
            expectedText = command.expectedVisibleText,
            expectedTextAbsentBefore = evidence.expectedTextAbsentBefore,
            beforeFingerprint = evidence.beforeFingerprint,
            currentFingerprint = evidence.currentFingerprint,
            visibleText = evidence.visibleText.toList()
        ) == WorkflowStepResultVerification.Decision.VERIFIED
        dispatchCompletedAtElapsedNanos = null
        snapshot = engine.markVerified(current, verified)
        return snapshot!!
    }

    @Synchronized
    fun cancel(): WorkflowSnapshot {
        val current = requireSnapshot()
        snapshot = engine.cancel(current)
        return snapshot!!
    }

    @Synchronized
    fun current(): WorkflowSnapshot = requireSnapshot()

    /** Read-only command access for a trusted platform host to construct evidence. */
    @Synchronized
    fun currentCommandForHost(): OperatorStep? {
        val current = requireSnapshot()
        return plan?.steps?.getOrNull(current.currentStep)?.command?.copy()
    }

    /** Fail a freshly approved step before dispatch when its live precondition is unavailable. */
    @Synchronized
    fun failBeforeDispatch(reason: String): WorkflowSnapshot {
        val current = requireSnapshot()
        check(current.status == WorkflowStatus.RUNNING) {
            "A freshly approved step is required before reporting a pre-dispatch failure"
        }
        snapshot = engine.markFailed(current, reason.take(240))
        return snapshot!!
    }

    private fun requireSnapshot(): WorkflowSnapshot =
        checkNotNull(snapshot) { "No macro plan has been started" }
}
