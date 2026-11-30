package in.shraddha.ai.core.brain

/**
 * Safe lifecycle boundary for IndependentBrain plans.
 *
 * All execution adapters should use this controller rather than calling
 * IndependentBrain.recordStepResult directly. It enforces dependency order,
 * explicit approval, one-time receipts, pause/stop behavior and evidence checks.
 *
 * Approval persistence is injected so Android can use its encrypted journal and
 * desktop can use its own protected store. The in-memory implementation is for
 * wiring only and must not be used where approval must survive process restarts.
 */
interface StepApprovalLedger {
    fun isApproved(planId: String, stepId: String): Boolean
    fun approve(planId: String, stepIds: Set<String>)
    fun revokePlan(planId: String)
}

class InMemoryStepApprovalLedger : StepApprovalLedger {
    private val approved = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    override fun isApproved(planId: String, stepId: String): Boolean =
        stepId in approved[planId].orEmpty()

    override fun approve(planId: String, stepIds: Set<String>) {
        approved.compute(planId) { _, old -> old.orEmpty() + stepIds }
    }

    override fun revokePlan(planId: String) {
        approved.remove(planId)
    }
}

data class WorkflowGateSnapshot(
    val entry: TaskJournalEntry,
    val readyStep: TaskStep?,
    val pendingApprovalSteps: List<TaskStep>,
    val blockedReason: String? = null
)

/**
 * Thread-safe command boundary around the deterministic IndependentBrain state machine.
 * This class does not execute tools itself; adapters may execute only the returned ready step.
 */
class IndependentBrainWorkflowController(
    private val brain: IndependentBrain,
    private val journal: TaskJournal,
    private val approvals: StepApprovalLedger,
    private val clock: BrainClock
) {
    private val lock = Any()

    fun start(planId: String): WorkflowGateSnapshot = synchronized(lock) {
        val current = requireEntry(planId)
        require(current.status == TaskStatus.PLANNED) {
            "Only a newly planned workflow can be started; current status is ${current.status}."
        }
        validatePlan(current.plan)
        val next = current.copy(status = TaskStatus.RUNNING, updatedAtEpochMs = clock.nowEpochMs())
        journal.save(next)
        snapshot(next)
    }

    /** Records explicit human approval for exact step IDs and cannot approve BLOCK steps. */
    fun approve(planId: String, stepIds: Set<String>, explicitlyConfirmed: Boolean): WorkflowGateSnapshot =
        synchronized(lock) {
            require(explicitlyConfirmed) { "Explicit user confirmation is required." }
            require(stepIds.isNotEmpty()) { "Select at least one exact step to approve." }
            val current = requireEntry(planId)
            require(current.status in setOf(TaskStatus.PLANNED, TaskStatus.WAITING_APPROVAL, TaskStatus.RUNNING)) {
                "This workflow cannot receive approval in status ${current.status}."
            }
            validatePlan(current.plan)
            val byId = current.plan.steps.associateBy { it.id }
            require(stepIds.all { it in byId }) { "Approval contains a step outside this plan." }
            require(stepIds.all { byId.getValue(it).approval != ApprovalPolicy.BLOCK }) {
                "A blocked step cannot be approved."
            }
            approvals.approve(planId, stepIds)
            val next = current.copy(status = TaskStatus.RUNNING, updatedAtEpochMs = clock.nowEpochMs())
            journal.save(next)
            snapshot(next)
        }

    fun pause(planId: String): WorkflowGateSnapshot = synchronized(lock) {
        val current = requireEntry(planId)
        require(current.status == TaskStatus.RUNNING) { "Only a running workflow can be paused." }
        val next = current.copy(status = TaskStatus.PAUSED, updatedAtEpochMs = clock.nowEpochMs())
        journal.save(next)
        snapshot(next)
    }

    fun resume(planId: String): WorkflowGateSnapshot = synchronized(lock) {
        val current = requireEntry(planId)
        require(current.status == TaskStatus.PAUSED && !current.stopRequested) {
            "Only a paused, non-stopped workflow can resume."
        }
        val next = current.copy(status = TaskStatus.RUNNING, updatedAtEpochMs = clock.nowEpochMs())
        journal.save(next)
        snapshot(next)
    }

    fun stop(planId: String): WorkflowGateSnapshot = synchronized(lock) {
        val current = requireEntry(planId)
        require(current.status in setOf(
            TaskStatus.PLANNED, TaskStatus.WAITING_APPROVAL, TaskStatus.RUNNING,
            TaskStatus.PAUSED, TaskStatus.NEEDS_REVIEW
        )) { "A terminal workflow cannot be stopped or rewritten." }
        approvals.revokePlan(planId)
        val next = current.copy(
            status = TaskStatus.CANCELLED,
            stopRequested = true,
            updatedAtEpochMs = clock.nowEpochMs()
        )
        journal.save(next)
        snapshot(next, "Workflow stopped; no further steps may be dispatched.")
    }

    /**
     * Call after an adapter executes exactly the currently-ready step.
     * Unverified outcomes are recorded as NEEDS_REVIEW and cannot silently advance.
     */
    fun recordResult(
        planId: String,
        stepId: String,
        rawResult: String,
        verifier: OutcomeVerifier
    ): WorkflowGateSnapshot = synchronized(lock) {
        val current = requireEntry(planId)
        require(current.status == TaskStatus.RUNNING && !current.stopRequested) {
            "Workflow is not in a dispatchable state."
        }
        val ready = nextReady(current)
        require(ready?.id == stepId) {
            "Step is not currently executable. Dependencies or approval may be pending."
        }
        require(current.receipts[stepId] == null) { "This step already has a receipt; duplicate execution is blocked." }
        val updated = brain.recordStepResult(planId, stepId, rawResult, verifier)
        snapshot(updated)
    }

    /**
     * Manual recovery for a process-interrupted side effect. The user must inspect the
     * target app and provide evidence. Confirmed completion is receipted; confirmed
     * non-execution can resume only after explicit confirmation and fresh step approval.
     * An outcome that remains uncertain cannot be resumed.
     */
    fun reconcileInterrupted(
        planId: String,
        stepId: String,
        observedCompleted: Boolean,
        evidence: String,
        explicitlyConfirmed: Boolean
    ): WorkflowGateSnapshot = synchronized(lock) {
        require(explicitlyConfirmed) { "Explicit user confirmation is required for recovery." }
        require(evidence.isNotBlank() && evidence.length <= 2_000) { "Target-side recovery evidence is required." }
        val current = requireEntry(planId)
        require(current.status == TaskStatus.NEEDS_REVIEW && !current.stopRequested) {
            "Only an interrupted workflow awaiting review can be reconciled."
        }
        val step = current.plan.steps.firstOrNull { it.id == stepId }
            ?: throw IllegalArgumentException("Unknown interrupted step.")
        val existing = current.receipts[stepId]
        require(existing?.status == TaskStatus.NEEDS_REVIEW) {
            "Only the exact interrupted step can be reconciled; unstarted steps cannot be marked complete."
        }
        val receipts = if (observedCompleted) {
            current.receipts + (stepId to StepReceipt(
                stepId, TaskStatus.COMPLETED,
                "Manually inspected and confirmed complete by the user.",
                evidence.take(2_000), null, (existing?.attempt ?: 0) + 1
            ))
        } else current.receipts + (stepId to StepReceipt(
            stepId, TaskStatus.NOT_EXECUTED,
            "User inspected the target and confirmed that this action did not execute.",
            evidence.take(2_000), null, (existing?.attempt ?: 0) + 1
        ))
        val allComplete = current.plan.steps.all { receipts[it.id]?.status == TaskStatus.COMPLETED }
        val next = current.copy(
            status = if (allComplete) TaskStatus.COMPLETED else TaskStatus.NEEDS_REVIEW,
            receipts = receipts,
            updatedAtEpochMs = clock.nowEpochMs()
        )
        journal.save(next)
        if (next.status == TaskStatus.COMPLETED) approvals.revokePlan(planId)
        snapshot(next, if (observedCompleted) "Manual recovery evidence recorded; no action was replayed." else "Confirmed not executed; explicit resume and fresh approval are required.")
    }

    /** Resume only after every interrupted step is confirmed complete or confirmed not executed. */
    fun resumeAfterReview(planId: String, explicitlyConfirmed: Boolean): WorkflowGateSnapshot = synchronized(lock) {
        require(explicitlyConfirmed) { "Explicit confirmation is required to resume after review." }
        val current = requireEntry(planId)
        require(current.status == TaskStatus.NEEDS_REVIEW && !current.stopRequested) {
            "Workflow is not awaiting manual recovery."
        }
        require(current.receipts.values.all {
            it.status == TaskStatus.COMPLETED || it.status == TaskStatus.NOT_EXECUTED
        }) {
            "Every interrupted side effect must be reconciled before workflow continuation."
        }
        val completedReceipts = current.receipts.filterValues { it.status == TaskStatus.COMPLETED }
        val allDone = current.plan.steps.all { completedReceipts[it.id]?.status == TaskStatus.COMPLETED }
        // A confirmed non-execution may be retried only after this explicit resume action.
        // Revoke every prior approval so the user must approve those steps again.
        approvals.revokePlan(planId)
        val next = current.copy(
            status = if (allDone) TaskStatus.COMPLETED else TaskStatus.RUNNING,
            receipts = completedReceipts,
            updatedAtEpochMs = clock.nowEpochMs()
        )
        journal.save(next)
        snapshot(next, "Manual recovery accepted. Previously approved actions require fresh approval.")
    }

    fun inspect(planId: String): WorkflowGateSnapshot = synchronized(lock) {
        snapshot(requireEntry(planId))
    }

    private fun validatePlan(plan: TaskPlan) {
        require(plan.steps.isNotEmpty()) { "An empty or clarification-only plan cannot be started." }
        val ids = plan.steps.map { it.id }
        require(ids.all(String::isNotBlank) && ids.distinct().size == ids.size) {
            "Plan step IDs must be non-empty and unique."
        }
        require(plan.steps.all { it.idempotencyKey.isNotBlank() } &&
            plan.steps.map { it.idempotencyKey }.distinct().size == plan.steps.size) {
            "Plan idempotency keys must be non-empty and unique."
        }
        val seen = mutableSetOf<String>()
        plan.steps.forEach { step ->
            require(step.id !in step.dependsOn) { "A step cannot depend on itself." }
            require(step.dependsOn.all { it in seen }) {
                "Every dependency must refer to an earlier step; invalid dependency in ${step.id}."
            }
            seen += step.id
        }
    }

    private fun snapshot(entry: TaskJournalEntry, reason: String? = null): WorkflowGateSnapshot =
        WorkflowGateSnapshot(
            entry = entry,
            readyStep = if (entry.status == TaskStatus.RUNNING) nextReady(entry) else null,
            pendingApprovalSteps = entry.plan.steps.filter {
                it.approval == ApprovalPolicy.BLOCK ||
                    (it.approval != ApprovalPolicy.AUTO && !approvals.isApproved(entry.plan.id, it.id))
            },
            blockedReason = reason
        )

    private fun nextReady(entry: TaskJournalEntry): TaskStep? {
        if (entry.status != TaskStatus.RUNNING || entry.stopRequested) return null
        return entry.plan.steps.firstOrNull { step ->
            entry.receipts[step.id] == null &&
                step.dependsOn.all { entry.receipts[it]?.status == TaskStatus.COMPLETED } &&
                step.approval != ApprovalPolicy.BLOCK &&
                (step.approval == ApprovalPolicy.AUTO || approvals.isApproved(entry.plan.id, step.id))
        }
    }

    private fun requireEntry(planId: String): TaskJournalEntry =
        requireNotNull(journal.get(planId)) { "Unknown workflow: $planId" }
}
