package `in`.shraddha.ai.future

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONArray
import org.json.JSONObject

enum class ProjectWorkflowState { IDLE, RUNNING, PAUSED, FAILED, COMPLETED }
data class ProjectWorkflowSnapshot(
    val projectId: String,
    val state: ProjectWorkflowState,
    val currentMilestoneId: String?,
    val completedMilestoneIds: List<String>,
    val updatedAt: Long,
    val message: String,
    val revision: Long
)

/** Durable encrypted workflow journal. Recovery pauses interrupted work; it never replays side effects. */
class ProjectWorkflowStore @JvmOverloads constructor(
    context: Context,
    private val store: EncryptedFeatureStore = EncryptedFeatureStore(context.applicationContext)
) {

    @Synchronized fun load(projectId: String): Result<ProjectWorkflowSnapshot?> = runCatching {
        validateId(projectId)
        val raw = store.get(key(projectId)).getOrThrow()
        if (raw.isBlank()) null else decode(raw)
    }

    /** Legacy ID-only recovery cannot verify the owning project plan. */
    @Deprecated("Use recoverInterrupted(plan) so the checkpoint is validated before recovery.")
    @Synchronized fun recoverInterrupted(projectId: String): Result<ProjectWorkflowSnapshot?> = synchronized(recoveryLock) {
        if (projectId in recoveredProjectIds) return@synchronized load(projectId)
        val result = runCatching {
            validateId(projectId)
            val raw = store.get(key(projectId)).getOrThrow()
            if (raw.isBlank()) return@runCatching null
            decode(raw).let { snapshot ->
                if (snapshot.state == ProjectWorkflowState.RUNNING) {
                    snapshot.copy(
                        state = ProjectWorkflowState.PAUSED,
                        updatedAt = System.currentTimeMillis(),
                        message = "Recovered after interruption. Review the last checkpoint before resuming; no action was replayed.",
                        revision = nextRevision(snapshot.revision)
                    ).also { save(it).getOrThrow() }
                } else snapshot
            }
        }
        if (result.isSuccess) recoveredProjectIds.add(projectId)
        result
    }

    @Synchronized fun recoverInterrupted(plan: ProjectPlan): Result<ProjectWorkflowSnapshot?> =
        synchronized(recoveryLock) {
            val planValidation = runCatching { validatePlan(plan) }
            if (planValidation.isFailure) {
                return@synchronized Result.failure(planValidation.exceptionOrNull()!!)
            }
            if (plan.id in recoveredProjectIds) {
                return@synchronized load(plan.id).mapCatching { snapshot ->
                    snapshot?.also { validateSnapshotForPlan(plan, it) }
                }
            }
            runCatching {
                val raw = store.get(key(plan.id)).getOrThrow()
                if (raw.isBlank()) {
                    recoveredProjectIds.add(plan.id)
                    null
                } else {
                    val snapshot = decode(raw)
                    // Validate before changing durable state: a mismatched plan must never
                    // cause a valid journal to be paused or rewritten.
                    validateSnapshotForPlan(plan, snapshot)
                    val recovered = if (snapshot.state == ProjectWorkflowState.RUNNING) {
                        snapshot.copy(
                            state = ProjectWorkflowState.PAUSED,
                            updatedAt = System.currentTimeMillis(),
                            message = "Recovered after interruption. Review the last checkpoint before resuming; no action was replayed.",
                            revision = nextRevision(snapshot.revision)
                        ).also {
                            validateSnapshotForPlan(plan, it)
                            save(it).getOrThrow()
                        }
                    } else snapshot
                    recoveredProjectIds.add(plan.id)
                    recovered
                }
            }
        }

    /** Exports every durable workflow checkpoint without replaying interrupted work. */
    @Synchronized
    fun exportForBackup(): Result<List<ProjectWorkflowSnapshot>> = runCatching {
        val records = store.getAllWithPrefixes(setOf("project_workflow_")).getOrThrow().toSortedMap()
        require(records.size <= 20) {
            "Project workflow history exceeds the portable backup limit; archive or remove old projects first."
        }
        val snapshots = records.map { (recordKey, raw) ->
            require(raw.isNotBlank()) { "A workflow index references an empty encrypted checkpoint." }
            decode(raw).also { snapshot ->
                require(recordKey == key(snapshot.projectId)) {
                    "Workflow index does not match its encrypted project checkpoint."
                }
            }
        }.map { snapshot ->
            if (snapshot.state == ProjectWorkflowState.RUNNING) snapshot.copy(
                state = ProjectWorkflowState.PAUSED,
                updatedAt = System.currentTimeMillis(),
                message = "Recovered from backup. Review the last checkpoint before resuming; no action was replayed.",
                revision = nextRevision(snapshot.revision)
            ) else snapshot
        }
        validateBackupSnapshots(snapshots).getOrThrow()
        snapshots
    }

    @Synchronized
    fun validateBackupSnapshots(snapshots: List<ProjectWorkflowSnapshot>): Result<Unit> = runCatching {
        require(snapshots.size <= 20) { "Backup contains too many Project Lab workflow checkpoints." }
        require(snapshots.map { it.projectId }.distinct().size == snapshots.size) {
            "Backup contains duplicate Project Lab workflow IDs."
        }
        snapshots.forEach { snapshot ->
            validateId(snapshot.projectId)
            require(snapshot.updatedAt > 0L && snapshot.revision in 1 until Long.MAX_VALUE &&
                (snapshot.state != ProjectWorkflowState.RUNNING || snapshot.revision < Long.MAX_VALUE - 1L) &&
                snapshot.message.length <= 1000 && snapshot.message.none {
                    it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
                })
            require(snapshot.completedMilestoneIds.size <= 30 &&
                snapshot.completedMilestoneIds.distinct().size == snapshot.completedMilestoneIds.size &&
                snapshot.completedMilestoneIds.all { it.matches(MILESTONE_ID) })
            require(snapshot.currentMilestoneId == null || snapshot.currentMilestoneId.matches(MILESTONE_ID))
        }
    }

    /** Replaces the workflow journal atomically; RUNNING records are always restored as PAUSED. */
    @Synchronized
    fun restoreFromBackup(snapshots: List<ProjectWorkflowSnapshot>): Result<Unit> = runCatching {
        validateBackupSnapshots(snapshots).getOrThrow()
        val safeSnapshots = snapshots.map { snapshot ->
            if (snapshot.state == ProjectWorkflowState.RUNNING) snapshot.copy(
                state = ProjectWorkflowState.PAUSED,
                updatedAt = System.currentTimeMillis(),
                message = "Restored from backup. Review the last checkpoint before resuming; no action was replayed.",
                revision = nextRevision(snapshot.revision)
            ) else snapshot
        }
        val values = linkedMapOf<String, String>()
        safeSnapshots.forEach { snapshot ->
            values[key(snapshot.projectId)] = JSONObject()
                .put("schema", 1).put("projectId", snapshot.projectId)
                .put("state", snapshot.state.name)
                .put("currentMilestoneId", snapshot.currentMilestoneId ?: JSONObject.NULL)
                .put("completed", JSONArray(snapshot.completedMilestoneIds))
                .put("updatedAt", snapshot.updatedAt)
                .put("message", snapshot.message.take(1000))
                .put("revision", snapshot.revision).toString()
        }
        val oldKeys = store.getKeysWithPrefixes(setOf("project_workflow_")).getOrThrow()
        store.putAllAndRemove(values, oldKeys - values.keys).getOrThrow()
    }

    @Synchronized fun start(plan: ProjectPlan): Result<ProjectWorkflowSnapshot> = runCatching {
        validatePlan(plan)
        val previous = load(plan.id).getOrThrow()
        if (previous != null) validateSnapshotForPlan(plan, previous)
        require(previous == null || previous.state in setOf(ProjectWorkflowState.IDLE, ProjectWorkflowState.COMPLETED)) {
            "This project workflow is paused or failed; resume it from its last checkpoint instead of restarting."
        }
        val done = plan.milestones.filter { it.state == MilestoneState.DONE }.map { it.id }
        val next = plan.milestones.firstOrNull { it.id !in done && it.dependsOn.all(done::contains) }
        val state = if (next == null) ProjectWorkflowState.COMPLETED else ProjectWorkflowState.RUNNING
        val snapshot = ProjectWorkflowSnapshot(plan.id, state, next?.id, done, System.currentTimeMillis(),
            if (next == null) "All milestones are already complete." else "Workflow started. Next milestone is ready for execution.",
            nextRevision(previous?.revision ?: 0L))
        save(snapshot).getOrThrow(); snapshot
    }

    /** Prepare a checkpoint without writing so the plan and journal can commit atomically together. */
    @Synchronized fun prepareCheckpoint(
        plan: ProjectPlan,
        milestoneId: String,
        message: String
    ): Result<ProjectWorkflowSnapshot> = runCatching {
        validatePlan(plan)
        require(message.length <= 1000 && message.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Workflow checkpoint message contains invalid control characters." }
        val current = load(plan.id).getOrThrow() ?: error("Start the workflow before recording a checkpoint.")
        validateSnapshotForPlan(plan, current)
        require(current.state == ProjectWorkflowState.RUNNING) { "Workflow is not running." }
        val milestone = plan.milestones.firstOrNull { it.id == milestoneId } ?: error("Milestone does not exist.")
        require(current.currentMilestoneId == milestoneId) { "Only the current workflow milestone can be checkpointed." }
        require(milestone.dependsOn.all(current.completedMilestoneIds::contains)) { "Milestone dependencies are not complete." }
        require(message.isNotBlank() && message.length <= 1000) { "Checkpoint message must contain 1-1000 characters." }
        val done = (current.completedMilestoneIds + milestoneId).distinct()
        val next = plan.milestones.firstOrNull { it.id !in done && it.dependsOn.all(done::contains) }
        current.copy(
            state = if (next == null) ProjectWorkflowState.COMPLETED else ProjectWorkflowState.RUNNING,
            currentMilestoneId = next?.id,
            completedMilestoneIds = done,
            updatedAt = System.currentTimeMillis(),
            message = message.trim(),
            revision = nextRevision(current.revision)
        )
    }

    @Deprecated("Use prepareCheckpoint with ProjectPlanStore.saveWithWorkflow for an atomic plan+journal commit.")
    @Synchronized fun checkpoint(
        plan: ProjectPlan,
        milestoneId: String,
        message: String
    ): Result<ProjectWorkflowSnapshot> = runCatching {
        prepareCheckpoint(plan, milestoneId, message).getOrThrow().also { save(it).getOrThrow() }
    }

    @Synchronized fun pause(projectId: String, reason: String = "Paused by user."): Result<ProjectWorkflowSnapshot> = transition(projectId, setOf(ProjectWorkflowState.RUNNING), ProjectWorkflowState.PAUSED, reason)

    @Synchronized fun resume(plan: ProjectPlan): Result<ProjectWorkflowSnapshot> = runCatching {
        validatePlan(plan)
        val current = load(plan.id).getOrThrow() ?: error("No workflow exists for this project.")
        validateSnapshotForPlan(plan, current)
        require(current.state in setOf(ProjectWorkflowState.PAUSED, ProjectWorkflowState.FAILED)) {
            "Cannot resume workflow from ${current.state}."
        }
        val currentId = current.currentMilestoneId ?: error("No pending milestone is available to resume.")
        val currentMilestone = plan.milestones.firstOrNull { it.id == currentId }
            ?: error("The saved workflow points to a milestone that no longer exists in this project.")
        require(currentMilestone.dependsOn.all(current.completedMilestoneIds::contains)) {
            "The saved workflow checkpoint does not satisfy the current milestone dependencies."
        }
        current.copy(
            state = ProjectWorkflowState.RUNNING,
            updatedAt = System.currentTimeMillis(),
            message = "Workflow resumed. Continue from the last durable checkpoint; do not repeat completed steps.",
            revision = nextRevision(current.revision)
        ).also { save(it).getOrThrow() }
    }

    @Deprecated("Use resume(plan) to validate the current project and checkpoint before resuming.")
    @Synchronized fun resume(projectId: String): Result<ProjectWorkflowSnapshot> =
        transition(projectId, setOf(ProjectWorkflowState.PAUSED, ProjectWorkflowState.FAILED), ProjectWorkflowState.RUNNING, "Workflow resumed. Continue from the last durable checkpoint; do not repeat completed steps.")
    @Synchronized fun fail(projectId: String, reason: String): Result<ProjectWorkflowSnapshot> = transition(projectId, setOf(ProjectWorkflowState.RUNNING), ProjectWorkflowState.FAILED, reason)

    /** Prepare a rollback without writing so plan and journal changes can commit atomically. */
    @Synchronized fun prepareRollbackLastCheckpoint(
        plan: ProjectPlan
    ): Result<Pair<ProjectPlan, ProjectWorkflowSnapshot>> = runCatching {
        validatePlan(plan)
        val current = load(plan.id).getOrThrow() ?: error("No workflow history exists for this project.")
        validateSnapshotForPlan(plan, current)
        require(current.state != ProjectWorkflowState.RUNNING) { "Pause the workflow before rollback." }
        require(current.completedMilestoneIds.isNotEmpty()) { "There is no completed checkpoint to roll back." }
        val removed = current.completedMilestoneIds.last()
        val resetIds = mutableSetOf(removed)
        var changed: Boolean
        do {
            changed = false
            plan.milestones.forEach { milestone ->
                if (milestone.dependsOn.any { it in resetIds } && resetIds.add(milestone.id)) changed = true
            }
        } while (changed)
        val remaining = current.completedMilestoneIds.filterNot { it in resetIds }
        val updatedPlan = plan.copy(milestones = plan.milestones.map { milestone ->
            if (milestone.id in resetIds) milestone.copy(state = MilestoneState.TODO, note = "") else milestone
        })
        val next = updatedPlan.milestones.firstOrNull { it.id !in remaining && it.dependsOn.all(remaining::contains) }
        val snapshot = current.copy(
            state = ProjectWorkflowState.PAUSED,
            currentMilestoneId = next?.id,
            completedMilestoneIds = remaining,
            updatedAt = System.currentTimeMillis(),
            message = "Rolled back checkpoint $removed. Review the project plan before resuming.",
            revision = nextRevision(current.revision)
        )
        updatedPlan to snapshot
    }

    /** Backwards-compatible journal-only rollback; Project Lab uses the atomic plan+workflow store operation. */
    @Deprecated("Use prepareRollbackLastCheckpoint with ProjectPlanStore.saveWithWorkflow for an atomic plan+journal commit.")
    @Synchronized fun rollbackLastCheckpoint(
        plan: ProjectPlan
    ): Result<Pair<ProjectPlan, ProjectWorkflowSnapshot>> = runCatching {
        prepareRollbackLastCheckpoint(plan).getOrThrow().also { (_, snapshot) -> save(snapshot).getOrThrow() }
    }

    private fun transition(id: String, allowed: Set<ProjectWorkflowState>, target: ProjectWorkflowState, message: String): Result<ProjectWorkflowSnapshot> = runCatching {
        validateId(id)
        val current = load(id).getOrThrow() ?: error("No workflow exists for this project.")
        require(current.state in allowed) { "Cannot change workflow from ${current.state} to $target." }
        if (target == ProjectWorkflowState.RUNNING) {
            require(current.currentMilestoneId != null) { "No pending milestone is available to resume." }
        }
        current.copy(state = target, updatedAt = System.currentTimeMillis(), message = message.take(1000), revision = nextRevision(current.revision))
            .also { save(it).getOrThrow() }
    }

    private fun save(snapshot: ProjectWorkflowSnapshot): Result<Unit> =
        store.put(key(snapshot.projectId), JSONObject().put("schema", 1).put("projectId", snapshot.projectId)
            .put("state", snapshot.state.name).put("currentMilestoneId", snapshot.currentMilestoneId ?: JSONObject.NULL)
            .put("completed", JSONArray(snapshot.completedMilestoneIds)).put("updatedAt", snapshot.updatedAt)
            .put("message", snapshot.message.take(1000)).put("revision", snapshot.revision).toString())

    private fun decode(raw: String): ProjectWorkflowSnapshot {
        val json = JSONObject(raw)
        require(json.getInt("schema") == 1) { "Unsupported project workflow journal version." }
        val completed = json.getJSONArray("completed")
        val ids = (0 until completed.length()).map { completed.getString(it) }
        require(ids.size <= 30 && ids.distinct().size == ids.size && ids.all { it.matches(MILESTONE_ID) }) {
            "Workflow checkpoint list is invalid."
        }
        val state = ProjectWorkflowState.valueOf(json.getString("state"))
        val revision = json.getLong("revision")
        val message = json.optString("message")
        require(message.length <= 1000 && message.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Workflow checkpoint message is invalid." }
        return ProjectWorkflowSnapshot(json.getString("projectId"), state,
            json.optString("currentMilestoneId").takeIf { it.isNotBlank() && it != "null" }, ids,
            json.getLong("updatedAt"), message, revision)
            .also {
                validateId(it.projectId)
                require(it.updatedAt > 0 && it.revision in 1 until Long.MAX_VALUE &&
                    it.message.none { ch ->
                        ch.isISOControl() || Character.getType(ch.code) == Character.FORMAT.toInt()
                    }) { "Workflow checkpoint message contains invalid control characters." }
            }
    }

    private fun validateSnapshotForPlan(plan: ProjectPlan, snapshot: ProjectWorkflowSnapshot) {
        require(snapshot.projectId == plan.id) { "Workflow snapshot belongs to a different project." }
        val ids = plan.milestones.map { it.id }.toSet()
        val completed = snapshot.completedMilestoneIds.toSet()
        val planCompleted = plan.milestones.filter { it.state == MilestoneState.DONE }.map { it.id }.toSet()
        require(snapshot.state == ProjectWorkflowState.IDLE || completed == planCompleted) {
            "Workflow checkpoints do not match completed project milestones."
        }
        require(completed.size == snapshot.completedMilestoneIds.size && completed.all { it in ids }) {
            "Workflow snapshot contains unknown or duplicate completed milestones."
        }
        val current = snapshot.currentMilestoneId?.let { currentId ->
            plan.milestones.firstOrNull { it.id == currentId }
                ?: error("Workflow snapshot points to an unknown current milestone.")
        }
        require(current == null || (current.id !in completed && current.dependsOn.all(completed::contains))) {
            "Workflow snapshot current milestone is inconsistent with its completed checkpoints."
        }
        val expectedCurrent = plan.milestones.firstOrNull {
            it.id !in completed && it.dependsOn.all(completed::contains)
        }
        require(snapshot.state == ProjectWorkflowState.IDLE ||
            snapshot.currentMilestoneId == expectedCurrent?.id) {
            "Workflow snapshot skips or misidentifies the next available milestone."
        }
        require(snapshot.state != ProjectWorkflowState.RUNNING || current != null) {
            "A running workflow must identify its current milestone."
        }
        require(snapshot.state != ProjectWorkflowState.COMPLETED || completed.containsAll(ids)) {
            "A completed workflow must include every milestone checkpoint."
        }
    }

    private fun validatePlan(plan: ProjectPlan) {
        validateId(plan.id)
        require(plan.title.isNotBlank() && plan.title.length <= 160)
        require(plan.milestones.isNotEmpty() && plan.milestones.size <= 30)
        val ids = plan.milestones.map { it.id }
        require(ids.distinct().size == ids.size && ids.all { it.matches(MILESTONE_ID) })
        val byId = plan.milestones.associateBy { it.id }
        plan.milestones.forEach { milestone ->
            require(milestone.title.isNotBlank() && milestone.title.length <= 160 && milestone.note.length <= 500)
            require(milestone.dependsOn.distinct().size == milestone.dependsOn.size)
            require(milestone.dependsOn.all { it in byId && it != milestone.id })
            require(milestone.state != MilestoneState.DONE ||
                milestone.dependsOn.all { byId[it]?.state == MilestoneState.DONE })
        }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visited) return
            require(visiting.add(id)) { "Project milestone dependencies contain a cycle." }
            byId.getValue(id).dependsOn.forEach(::visit)
            visiting.remove(id)
            visited.add(id)
        }
        ids.forEach(::visit)
    }
    private fun nextRevision(current: Long): Long {
        require(current in 0 until (Long.MAX_VALUE - 1L)) {
            "Workflow revision limit reached; export the project before creating another checkpoint."
        }
        return current + 1L
    }

    private fun validateId(id: String) { require(id.matches(Regex("p-[A-Za-z0-9_-]{1,48}"))) { "Invalid project ID." } }
    private fun key(id: String) = "project_workflow_$id"
    private companion object {
        val MILESTONE_ID = Regex("[A-Za-z0-9_-]{1,40}")
        private val recoveryLock = Any()
        private val recoveredProjectIds = mutableSetOf<String>()
    }
}