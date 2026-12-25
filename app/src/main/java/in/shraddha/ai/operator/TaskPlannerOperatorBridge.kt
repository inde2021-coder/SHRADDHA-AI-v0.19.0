package `in`.shraddha.ai.operator

import `in`.shraddha.ai.future.Risk
import `in`.shraddha.ai.future.SelfReviewEngine
import `in`.shraddha.ai.future.ShraddhaIntegrationHub
import `in`.shraddha.ai.future.WorkflowStatus
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy

/**
 * Connects dependency-ordered plans to the real accessibility Operator.
 * The supplied executor must observe, dispatch and independently verify one step.
 * This bridge never executes a step before the hub reports RUNNING.
 */
data class PlannedOperatorAction(
    val id: String,
    val title: String,
    val step: OperatorStep,
    val dependsOn: Set<String> = emptySet(),
    val priority: Int = 3,
    val estimatedMinutes: Int = 1,
    val risk: Risk = Risk.READ_ONLY,
    val requiresApproval: Boolean = false
)

class TaskPlannerOperatorBridge(
    private val hub: ShraddhaIntegrationHub = ShraddhaIntegrationHub(),
    private val executeVerified: (OperatorStep, confirmed: Boolean) -> Boolean,
    private val audit: (event: String, outcome: String, detail: String) -> Unit = { _, _, _ -> },
    private val beforeExecute: (workflowId: String, action: PlannedOperatorAction) -> Boolean = { _, _ -> true },
    private val afterExecute: (workflowId: String, action: PlannedOperatorAction, verified: Boolean) -> Boolean = { _, _, _ -> true },
    private val shouldCancel: () -> Boolean = { false },
    /** Required for plans containing OPEN_APP: capture a new accessibility snapshot on demand. */
    private val captureFreshSnapshot: (() -> ScreenSnapshot?)? = null,
    /** Resolves only installed, launcher-visible app labels to their exact package names. */
    private val resolveAppPackage: ((String) -> String?)? = null,
    /** Waits at most the supplied timeout for Android to report the requested package in foreground. */
    private val awaitForegroundPackage: ((packageName: String, timeoutMillis: Long) -> Boolean)? = null
) {
    private val actions = linkedMapOf<String, PlannedOperatorAction>()
    private val verified = mutableSetOf<String>()
    private val dispatchGate = Any()
    @Volatile private var cancellationRequested = false

    companion object {
        private const val FOREGROUND_TIMEOUT_MS = 10_000L
    }

    @Synchronized
    fun createPlan(workflowId: String, title: String, planned: List<PlannedOperatorAction>): ShraddhaIntegrationHub.Session {
        require(planned.isNotEmpty() && planned.size <= 100)
        require(planned.map { it.id }.distinct().size == planned.size)
        planned.forEach { action ->
            require(action.id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid action ID: ${action.id}" }
            require(action.title.isNotBlank() && action.title.length <= 120) { "Every action needs a short, non-empty title." }
        }
        validateDependencyGraph(planned)
        val normalized = topologicalOrder(planned.map { action ->
            require(action.id.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            require(action.title.isNotBlank() && action.title.length <= 120)
            validateOperatorStep(action.step)
            val safety = OperatorSafetyPolicy.assess(
                action.step.action.name, action.step.target, action.step.value,
                action.step.expectedVisibleText, action.step.explicitlyAuthorizedByUser,
                action.step.requiredContextText
            )
            require(safety.risk != OperatorSafetyPolicy.Risk.BLOCK) {
                "Operator plan contains an action blocked by safety policy: ${safety.reason}"
            }
            val needsApproval = action.requiresApproval || action.step.requiresConfirmation ||
                action.risk == Risk.SENSITIVE || action.risk == Risk.IRREVERSIBLE ||
                safety.risk == OperatorSafetyPolicy.Risk.CONFIRM
            action.copy(
                risk = if (needsApproval) Risk.SENSITIVE else action.risk,
                requiresApproval = needsApproval
            )
        })
        // UI actions mutate one shared foreground screen. First put the declared dependency
        // graph into a stable topological order; only then add sequential edges. Otherwise a
        // valid but out-of-order input (for example C depends on A/B, listed as C,A,B) would
        // acquire an artificial cycle when the UI sequence edges are added.
        val session = hub.createPlan(workflowId, title, normalized.mapIndexed { index, action ->
            val orderedDependencies = action.dependsOn + listOfNotNull(
                normalized.getOrNull(index - 1)?.id
            )
            ShraddhaIntegrationHub.Action(action.id, action.title, orderedDependencies, action.priority,
                action.estimatedMinutes, action.risk, action.requiresApproval)
        })
        // Publish adapters only after the hub accepts the complete replacement plan.
        // Rejected plans must leave the active workflow and its adapters untouched.
        actions.clear()
        normalized.forEach { actions[it.id] = it }
        verified.clear()
        cancellationRequested = false
        audit("task_plan", "created", "workflow=${workflowId}; steps=${planned.size}")
        return session
    }

    /** Validate the action payload before a workflow can be registered. */
    private fun validateOperatorStep(step: OperatorStep) {
        require(step.target.length <= 160) { "Operator target is longer than 160 characters" }
        require(step.value.length <= 1_000) { "Operator input is longer than 1,000 characters" }
        require(step.expectedVisibleText.length <= 300) { "Expected verification text is too long" }
        require(step.requiredContextText.length <= 160) { "Required live context text is too long" }
        require(step.expectedMessageText.length <= 2_000) { "Expected message text is too long" }
        if (step.action in setOf(
                OperatorActionType.LONG_CLICK, OperatorActionType.SWIPE_UP,
                OperatorActionType.SWIPE_DOWN, OperatorActionType.SWIPE_LEFT,
                OperatorActionType.SWIPE_RIGHT
            )) {
            require(step.expectedVisibleText.isNotBlank()) {
                "Long press and swipe require a fresh visible postcondition before execution"
            }
        }
        if (step.action == OperatorActionType.CLICK_TEXT &&
            step.target.trim().lowercase(java.util.Locale.ROOT).let { label -> label in setOf("send", "send message", "भेजें", "भेजो", "सेंड") || label.contains("send") || label.contains("भेज") || label.contains("सेंड") }) {
            require(step.explicitlyAuthorizedByUser && step.requiredContextText.isNotBlank()) {
                "Send requires explicit user intent and a named recipient context"
            }
            require(step.expectedMessageText.isNotBlank() &&
                step.expectedVisibleText == step.expectedMessageText) {
                "Send requires the exact typed message as its independent postcondition"
            }
        }
        if (step.action == OperatorActionType.CLICK_TEXT &&
            step.target.trim().lowercase(java.util.Locale.ROOT) in setOf("post", "post button", "पोस्ट", "पोस्ट बटन") &&
            step.expectedMessageText.isNotBlank()) {
            require(step.explicitlyAuthorizedByUser && step.requiredContextText.isNotBlank() &&
                step.expectedVisibleText.isNotBlank()) {
                "Comment submission requires explicit intent, exact post context and a visible postcondition"
            }
        }
        if (step.action == OperatorActionType.LONG_CLICK) {
            require(step.value.isBlank()) { "LONG_CLICK does not accept a typed value" }
        }
        when (step.action) {
            OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.LONG_CLICK ->
                require(step.target.isNotBlank()) { "Action requires an explicit target" }
            OperatorActionType.SELECT_FILE -> {
                require(step.target.isNotBlank() && step.value.isBlank() &&
                    step.expectedVisibleText.equals(step.target, ignoreCase = true)) {
                    "SELECT_FILE requires an exact file name, no extra value and a matching postcondition"
                }
            }
            OperatorActionType.TYPE_TEXT -> {
                require(step.target.isNotBlank()) { "TYPE_TEXT requires an explicit field target" }
                require(step.value.isNotBlank()) { "TYPE_TEXT requires a non-empty value" }
            }
            OperatorActionType.BACK, OperatorActionType.HOME, OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN, OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT ->
                require(step.target.isBlank() && step.value.isBlank()) {
                    "Navigation actions do not accept a target or input value"
                }
        }
    }
    /**
     * Produce a stable topological ordering: among currently-ready steps, keep input order.
     * This makes the later single-screen sequencing edges compatible with every valid DAG.
     */
    private fun topologicalOrder(planned: List<PlannedOperatorAction>): List<PlannedOperatorAction> {
        val remaining = planned.associate { it.id to it.dependsOn.toMutableSet() }.toMutableMap()
        val ordered = mutableListOf<PlannedOperatorAction>()
        while (remaining.isNotEmpty()) {
            val next = planned.firstOrNull { candidate ->
                val dependencies = remaining[candidate.id] ?: return@firstOrNull false
                dependencies.all { dependency -> ordered.any { it.id == dependency } }
            } ?: error("Workflow dependencies cannot be ordered safely.")
            ordered += next
            remaining.remove(next.id)
        }
        return ordered
    }

    /**
     * Validate the complete dependency graph before creating a session or dispatching work.
     * Missing references and cycles are rejected rather than silently treated as ready steps.
     */
    private fun validateDependencyGraph(planned: List<PlannedOperatorAction>) {
        val ids = planned.map { it.id }.toSet()
        planned.forEach { action ->
            require(action.id !in action.dependsOn) {
                "Action ${action.id} cannot depend on itself."
            }
            val missing = action.dependsOn - ids
            require(missing.isEmpty()) {
                "Action ${action.id} references missing dependencies: ${missing.joinToString()}"
            }
        }
        val remaining = planned.associate { it.id to it.dependsOn.size }.toMutableMap()
        val dependents = mutableMapOf<String, MutableList<String>>()
        planned.forEach { action ->
            action.dependsOn.forEach { dependency ->
                dependents.getOrPut(dependency) { mutableListOf() }.add(action.id)
            }
        }
        val ready = remaining.filterValues { it == 0 }.keys.toMutableList()
        var visited = 0
        while (ready.isNotEmpty()) {
            val completed = ready.removeAt(0)
            visited++
            dependents[completed].orEmpty().forEach { dependent ->
                val next = (remaining[dependent] ?: 0) - 1
                remaining[dependent] = next
                if (next == 0) ready.add(dependent)
            }
        }
        require(visited == planned.size) {
            "Workflow dependencies contain a cycle. No action was started."
        }
    }

    /** Starts the plan and automatically runs only steps that do not require user approval. */
    @Synchronized
    fun start(): ShraddhaIntegrationHub.Session {
        val started = hub.start()
        audit("task_plan", "started", "workflow=${started.workflow.id}")
        return dispatchReadySteps(started)
    }

    /** Approval applies only to the currently displayed step; declining never dispatches it. */
    @Synchronized
    fun approveCurrentStep(accepted: Boolean): ShraddhaIntegrationHub.Session {
        val updated = hub.approveCurrentStep(accepted)
        audit("task_approval", if (accepted) "approved" else "declined",
            "workflow=${updated.workflow.id}; step=${updated.workflow.steps.getOrNull(updated.workflow.currentStep)?.id.orEmpty()}")
        return if (accepted) dispatchReadySteps(updated) else updated
    }

    @Synchronized
    fun current(): ShraddhaIntegrationHub.Session? = hub.current()

    fun cancel(): ShraddhaIntegrationHub.Session = synchronized(dispatchGate) {
        cancellationRequested = true
        val current = hub.current() ?: throw IllegalStateException("No active workflow to cancel")
        // Once an action is dispatched, let its independent verification finish. The
        // next step is cancelled at the safe boundary; the in-flight side effect is
        // never erased from history or mistaken for an undispatched cancellation.
        if (current.workflow.status in setOf(
                WorkflowStatus.COMPLETED, WorkflowStatus.FAILED, WorkflowStatus.CANCELLED,
                WorkflowStatus.VERIFYING
            )) current else hub.cancel()
    }

    private fun dispatchReadySteps(initial: ShraddhaIntegrationHub.Session): ShraddhaIntegrationHub.Session {
        var session = initial
        val requiresAppTransitionGuard = actions.values.any {
            it.step.action == OperatorActionType.OPEN_APP &&
                it.step.preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION
        }
        if (requiresAppTransitionGuard &&
            (captureFreshSnapshot == null || resolveAppPackage == null || awaitForegroundPackage == null)) {
            return hub.failCurrentStep("Multi-app execution requires fresh screen capture, exact package resolution and foreground verification adapters.")
        }
        val initialSnapshot = if (requiresAppTransitionGuard) {
            runCatching { captureFreshSnapshot?.invoke() }.getOrNull()
                ?: return hub.failCurrentStep("Initial foreground snapshot could not be captured; no app action was dispatched.")
        } else null
        if (initialSnapshot != null && (initialSnapshot.packageName.isBlank() || initialSnapshot.id.isBlank() ||
                initialSnapshot.capturedAt <= 0L)) {
            return hub.failCurrentStep("Initial foreground snapshot is invalid; no app action was dispatched.")
        }
        var expectedForegroundPackage: String? = initialSnapshot?.packageName
        var lastSnapshotId: String? = initialSnapshot?.id
        var lastCapturedAt: Long = initialSnapshot?.capturedAt ?: 0L
        while (session.workflow.status == WorkflowStatus.RUNNING) {
            if (runCatching { shouldCancel() }.getOrDefault(true)) {
                session = cancel()
                audit("task_plan", "cancelled", "workflow=${session.workflow.id}; next_step_not_dispatched")
                return session
            }
            val currentStep = session.workflow.steps.getOrNull(session.workflow.currentStep)
                ?: return hub.failCurrentStep("Planner index is outside the workflow")
            val action = actions[currentStep.id]
                ?: return hub.failCurrentStep("No approved Operator adapter exists for ${currentStep.id}")
            val approvalGranted = session.audit.any {
                it.actionId == action.id && it.event == "STEP_APPROVED"
            }
            val needsApproval = action.requiresApproval || action.step.requiresConfirmation ||
                action.risk == Risk.SENSITIVE || action.risk == Risk.IRREVERSIBLE
            if (needsApproval && !approvalGranted) {
                return hub.failCurrentStep("Sensitive action reached execution without step-specific approval")
            }
            var appAlreadyForeground = false
            if (requiresAppTransitionGuard &&
                action.step.preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION) {
                if (action.step.action == OperatorActionType.OPEN_APP) {
                    val targetPackage = runCatching { resolveAppPackage?.invoke(action.step.target) }
                        .getOrNull()?.takeIf { it.isNotBlank() }
                        ?: return hub.failCurrentStep("Requested app could not be resolved to one installed package.")
                    // Re-capture immediately before deciding whether launch is needed.
                    // The initial plan snapshot may be stale by the time this step runs.
                    val fresh = runCatching { captureFreshSnapshot?.invoke() }.getOrNull()
                        ?: return hub.failCurrentStep("Fresh foreground snapshot unavailable before app launch.")
                    if (fresh.id == lastSnapshotId || fresh.packageName != expectedForegroundPackage ||
                        fresh.packageName.isBlank() || fresh.capturedAt <= lastCapturedAt) {
                        return hub.failCurrentStep("Foreground app changed or screen evidence is stale; app launch was not dispatched.")
                    }
                    lastSnapshotId = fresh.id
                    lastCapturedAt = fresh.capturedAt
                    appAlreadyForeground = targetPackage == fresh.packageName
                } else {
                    val fresh = runCatching { captureFreshSnapshot?.invoke() }.getOrNull()
                        ?: return hub.failCurrentStep("Fresh screen snapshot unavailable; app-scoped action was not dispatched.")
                    if (fresh.id == lastSnapshotId || fresh.packageName != expectedForegroundPackage ||
                        fresh.packageName.isBlank() || fresh.capturedAt <= lastCapturedAt) {
                        return hub.failCurrentStep("Foreground app changed or screen evidence is stale; app-scoped action was not dispatched.")
                    }
                    lastSnapshotId = fresh.id
                    lastCapturedAt = fresh.capturedAt
                }
            }
            audit("operator_dispatch", "requested", "workflow=${session.workflow.id}; step=${action.id}")
            var journalFailed = false
            val dispatchPrepared = synchronized(dispatchGate) {
                if (cancellationRequested) {
                    false
                } else {
                    // Serialize cancellation with the durable write-ahead claim and
                    // workflow transition. A cancel can happen either before both or
                    // after the action is explicitly in VERIFYING, never between them.
                    val journalReady = runCatching { beforeExecute(session.workflow.id, action) }.getOrElse { false }
                    if (!journalReady) {
                        journalFailed = true
                        false
                    } else {
                        // If the process stops from this point onward, recovery treats
                        // dispatch as ambiguous and never replays it.
                        session = hub.markActionDispatched()
                        true
                    }
                }
            }
            if (!dispatchPrepared) {
                if (cancellationRequested) {
                    session = hub.current()?.takeIf { it.workflow.status == WorkflowStatus.CANCELLED }
                        ?: hub.cancel()
                    audit("task_plan", "cancelled", "workflow=${session.workflow.id}; before_dispatch")
                    return session
                }
                if (journalFailed) {
                    audit("operator_dispatch", "journal_failed", "workflow=${session.workflow.id}; step=${action.id}")
                    return hub.failCurrentStep("Secure action journal could not be committed; action was not executed")
                }
                return hub.failCurrentStep("Action dispatch was safely withheld.")
            }
            val executed = if (appAlreadyForeground) {
                audit("operator_dispatch", "already_foreground_no_relaunch", "workflow=${session.workflow.id}; step=${action.id}")
                true
            } else {
                runCatching { executeVerified(action.step, approvalGranted) }.getOrElse { false }
            }
            if (executed && requiresAppTransitionGuard &&
                action.step.action == OperatorActionType.OPEN_APP &&
                action.step.preferredPlatform != UniversalCommandPlatform.WINDOWS_COMPANION) {
                val targetPackage = runCatching { resolveAppPackage?.invoke(action.step.target) }.getOrNull()
                val foregroundReady = targetPackage != null &&
                    runCatching { awaitForegroundPackage?.invoke(targetPackage, FOREGROUND_TIMEOUT_MS) == true }.getOrDefault(false)
                val fresh = if (foregroundReady) runCatching { captureFreshSnapshot?.invoke() }.getOrNull() else null
                val transitionVerified = foregroundReady && fresh != null &&
                    fresh.packageName == targetPackage && fresh.id != lastSnapshotId &&
                    fresh.capturedAt > lastCapturedAt
                if (!transitionVerified) {
                    // The app may have opened, but without fresh package evidence it is not
                    // safe to mark this action complete or continue to another app.
                    runCatching { afterExecute(session.workflow.id, action, false) }
                    audit("operator_dispatch", "transition_unverified", "workflow=${session.workflow.id}; step=${action.id}")
                    return hub.failCurrentStep("App transition did not produce a fresh snapshot from the requested foreground package; workflow stopped.")
                }
                expectedForegroundPackage = targetPackage
                lastSnapshotId = fresh!!.id
                lastCapturedAt = fresh.capturedAt
            }
            val journalCommitted = runCatching { afterExecute(session.workflow.id, action, executed) }.getOrElse { false }
            if (!executed || !journalCommitted) {
                audit("operator_dispatch", "failed", "workflow=${session.workflow.id}; step=${action.id}")
                return hub.failCurrentStep(if (!executed) "Operator action failed or its screen result could not be verified" else "Action was verified but durable journal update failed; workflow stopped")
            }
            verified.add(action.id)
            session = hub.verifyCurrentStep(true)
            audit("operator_dispatch", "verified", "workflow=${session.workflow.id}; step=${action.id}")
            if (cancellationRequested && session.workflow.status !in setOf(
                    WorkflowStatus.COMPLETED, WorkflowStatus.FAILED, WorkflowStatus.CANCELLED
                )) {
                session = hub.current()?.let { latest ->
                    if (latest.workflow.status in setOf(
                            WorkflowStatus.COMPLETED, WorkflowStatus.FAILED, WorkflowStatus.CANCELLED
                        )) latest else hub.cancel()
                } ?: return session
                audit("task_plan", "cancelled", "workflow=${session.workflow.id}; current_dispatched_step_verified")
                return session
            }
            if (session.workflow.status == WorkflowStatus.COMPLETED) {
                session = hub.reviewCompletion(actions.values.map { item ->
                    SelfReviewEngine.Check("step_${item.id}", "Operator independently verified ${item.title}", item.id in verified)
                })
                audit("task_plan", if (session.workflow.status == WorkflowStatus.COMPLETED) "completed" else "review_failed",
                    "workflow=${session.workflow.id}; verified=${verified.size}")
            }
        }
        return session
    }
}
