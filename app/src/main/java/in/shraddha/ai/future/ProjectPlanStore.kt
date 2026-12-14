package `in`.shraddha.ai.future

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONArray
import org.json.JSONObject

/** Encrypted local-first storage for Project Lab milestone plans. */
class ProjectPlanStore @JvmOverloads constructor(
    context: Context,
    private val store: EncryptedFeatureStore = EncryptedFeatureStore(context.applicationContext),
    private val workflowStore: ProjectWorkflowStore = ProjectWorkflowStore(context.applicationContext, store)
) {

    @Synchronized
    fun loadAll(): Result<List<ProjectPlan>> = runCatching {
        val ids = readIndex()
        ids.map { id ->
            val raw = store.get(key(id)).getOrThrow()
            require(raw.isNotBlank()) { "Project index references missing encrypted data for $id; refusing to hide or overwrite the damaged project." }
            decode(raw).also { require(it.id == id) { "Project index does not match its encrypted record for $id." } }
        }.sortedByDescending { it.createdAt }
    }

    /** Snapshot and atomically replace the complete Project Lab plan collection. */
    @Synchronized
    fun exportForBackup(): Result<List<ProjectPlan>> = loadAll()

    @Synchronized
    fun validateJsonBackup(raw: String): Result<Unit> = runCatching {
        require(raw.isNotBlank() && raw.length <= MAX_BACKUP_CHARS) { "Project backup is empty or too large." }
        val root = JSONObject(raw)
        require(root.optString("format") == "shraddha-project-backup" &&
            root.optInt("version", -1) in 1..BACKUP_VERSION) { "Unsupported Project Lab backup format." }
        val array = root.optJSONArray("plans") ?: error("Project Lab backup is missing its plans.")
        require(array.length() in 0..MAX_PLANS) { "Backup must contain at most $MAX_PLANS Project Lab plans." }
        val plans = (0 until array.length()).map { decode(array.getJSONObject(it).toString()) }
        require(plans.map { it.id }.distinct().size == plans.size) { "Backup contains duplicate Project Lab plan IDs." }
        plans.forEach(::validate)
        val workflowArray = readWorkflowArray(root)
        val workflows = (0 until workflowArray.length()).map { decodeWorkflowBackup(workflowArray.getJSONObject(it)) }
        validateWorkflowsForPlans(plans, workflows)
    }

    @Synchronized
    fun milestoneIdsFromBackup(raw: String): Result<Map<String, Set<String>>> = runCatching {
        validateJsonBackup(raw).getOrThrow()
        val array = JSONObject(raw).getJSONArray("plans")
        (0 until array.length()).map { decode(array.getJSONObject(it).toString()) }
            .associate { plan -> plan.id to plan.milestones.map { it.id }.toSet() }
    }

    @Synchronized
    fun restoreJsonFromBackup(raw: String): Result<Unit> = runCatching {
        validateJsonBackup(raw).getOrThrow()
        val root = JSONObject(raw)
        val array = root.getJSONArray("plans")
        val plans = (0 until array.length()).map { decode(array.getJSONObject(it).toString()) }
        val workflowArray = readWorkflowArray(root)
        val workflows = (0 until workflowArray.length()).map { decodeWorkflowBackup(workflowArray.getJSONObject(it)) }
        restoreCompleteFromBackup(plans, workflows).getOrThrow()
    }

    @Synchronized
    fun restoreFromBackup(plans: List<ProjectPlan>): Result<Unit> =
        restoreCompleteFromBackup(plans, emptyList())

    @Synchronized
    private fun restoreCompleteFromBackup(
        plans: List<ProjectPlan>,
        workflows: List<ProjectWorkflowSnapshot>
    ): Result<Unit> = runCatching {
        require(plans.size <= MAX_PLANS) { "Backup contains too many Project Lab plans." }
        require(plans.map { it.id }.distinct().size == plans.size) { "Backup contains duplicate Project Lab plan IDs." }
        plans.forEach(::validate)
        validateWorkflowsForPlans(plans, workflows)
        val values = linkedMapOf<String, String>()
        plans.forEach { values[key(it.id)] = encode(it) }
        workflows.forEach { values["project_workflow_${it.projectId}"] = encodeWorkflow(it) }
        values[INDEX_KEY] = JSONArray(plans.sortedByDescending { it.createdAt }.map { it.id }).toString()
        val oldPlanKeys = store.getKeysWithPrefixes(setOf("project_plan_")).getOrThrow() - INDEX_KEY
        val oldWorkflowKeys = store.getKeysWithPrefixes(setOf("project_workflow_")).getOrThrow()
        val obsoleteKeys = (oldPlanKeys - values.keys) + (oldWorkflowKeys - values.keys)
        store.putAllAndRemove(values, obsoleteKeys).getOrThrow()
    }

    @Synchronized
    fun save(plan: ProjectPlan): Result<List<ProjectPlan>> = runCatching {
        validate(plan)
        // A project with an existing workflow journal must not be edited through the
        // plan-only path if that would desynchronize its durable checkpoints.
        val existingWorkflow = workflowStore.load(plan.id).getOrThrow()
        if (existingWorkflow != null) {
            validateWorkflowsForPlans(listOf(plan), listOf(existingWorkflow))
        }
        val previousIds = readIndex()
        require(plan.id in previousIds || previousIds.size < MAX_PLANS) {
            "Project Lab already contains $MAX_PLANS plans. Delete a project explicitly before creating another; existing plans are never silently evicted."
        }
        val ids = previousIds.filterNot { it == plan.id }.toMutableList()
        ids.add(0, plan.id)
        val retained = ids
        val values = linkedMapOf(
            key(plan.id) to encode(plan),
            INDEX_KEY to JSONArray(retained).toString()
        )
        val evictedIds = previousIds - retained.toSet()
        val evictedKeys = evictedIds.flatMap { listOf(key(it), "project_workflow_$it") }.toSet()
        store.putAllAndRemove(values, evictedKeys).getOrThrow()
        retained.map { id ->
            val raw = store.get(key(id)).getOrThrow()
            require(raw.isNotBlank()) { "Saved project data is missing for $id; refusing to report a partial save." }
            decode(raw).also { require(it.id == id) { "Project index does not match its encrypted record for $id." } }
        }.sortedByDescending { it.createdAt }
    }

    /** Atomically commit a project plan and its matching workflow checkpoint in one encrypted preference transaction. */
    @Synchronized
    fun saveWithWorkflow(
        plan: ProjectPlan,
        workflow: ProjectWorkflowSnapshot
    ): Result<List<ProjectPlan>> = runCatching {
        validate(plan)
        require(workflow.projectId == plan.id) { "Workflow checkpoint belongs to a different project." }
        validateWorkflowsForPlans(listOf(plan), listOf(workflow))
        val previousIds = readIndex()
        require(plan.id in previousIds || previousIds.size < MAX_PLANS) {
            "Project Lab already contains $MAX_PLANS plans. Delete a project explicitly before creating another; existing plans are never silently evicted."
        }
        val ids = previousIds.filterNot { it == plan.id }.toMutableList()
        ids.add(0, plan.id)
        val retained = ids
        val values = linkedMapOf(
            key(plan.id) to encode(plan),
            "project_workflow_${plan.id}" to encodeWorkflow(workflow),
            INDEX_KEY to JSONArray(retained).toString()
        )
        val evictedIds = previousIds - retained.toSet()
        val evictedKeys = evictedIds.flatMap { listOf(key(it), "project_workflow_$it") }.toSet()
        store.putAllAndRemove(values, evictedKeys).getOrThrow()
        retained.map { id ->
            val raw = store.get(key(id)).getOrThrow()
            require(raw.isNotBlank()) { "Saved project data is missing for $id; refusing to report a partial save." }
            decode(raw).also { require(it.id == id) { "Project index does not match its encrypted record for $id." } }
        }.sortedByDescending { it.createdAt }
    }

    @Synchronized
    fun delete(id: String): Result<List<ProjectPlan>> = runCatching {
        require(ID_PATTERN.matches(id)) { "Invalid project ID." }
        val ids = readIndex().filterNot { it == id }
        // Delete the encrypted record and update its index in one durable transaction.
        store.putAllAndRemove(
            mapOf(INDEX_KEY to JSONArray(ids).toString()),
            setOf(key(id), "project_workflow_$id")
        ).getOrThrow()
        ids.map { item ->
            val raw = store.get(key(item)).getOrThrow()
            require(raw.isNotBlank()) { "Project index references missing encrypted data for $item." }
            decode(raw).also { require(it.id == item) { "Project index does not match its encrypted record for $item." } }
        }.sortedByDescending { it.createdAt }
    }

    /** Portable, versioned backup. Exported JSON contains project data; keep the file private. */
    @Synchronized
    fun exportJson(): Result<String> = runCatching {
        val plans = loadAll().getOrThrow()
        val planIds = plans.map { it.id }.toSet()
        // Read the durable workflow journal, not a potentially stale UI snapshot.
        val storedWorkflows = workflowStore.exportForBackup().getOrThrow()
        require(storedWorkflows.all { it.projectId in planIds }) {
            "An orphaned workflow checkpoint has no matching project plan; export stopped to avoid silently omitting recovery data."
        }
        val includedWorkflows = storedWorkflows
        validateWorkflowsForPlans(plans, includedWorkflows)
        JSONObject()
            .put("format", "shraddha-project-backup")
            .put("version", BACKUP_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("plans", JSONArray().apply { plans.forEach { put(JSONObject(encode(it))) } })
             .put("workflows", JSONArray().apply { includedWorkflows.forEach { put(encodeWorkflowJson(it)) } })
            .toString(2)
    }

    /**
     * Validates the entire backup before writing anything. Existing IDs are rejected rather
     * than silently overwritten; the encrypted store is updated in one transaction.
     */
    @Synchronized
    fun importJson(raw: String): Result<List<ProjectPlan>> = runCatching {
        require(raw.isNotBlank() && raw.length <= MAX_BACKUP_CHARS) { "Backup is empty or exceeds the 1 MB limit." }
        val root = JSONObject(raw)
        require(root.getString("format") == "shraddha-project-backup") { "This is not a Shraddha Project Lab backup." }
        require(root.getInt("version") in 1..BACKUP_VERSION) { "Unsupported project backup version." }
        val array = root.getJSONArray("plans")
        require(array.length() in 1..MAX_PLANS) { "Backup must contain 1-$MAX_PLANS projects." }
        val imported = (0 until array.length()).map { decode(array.getJSONObject(it).toString()) }
        require(imported.map { it.id }.distinct().size == imported.size) { "Backup contains duplicate project IDs." }
        val workflowArray = readWorkflowArray(root)
        val importedWorkflows = (0 until workflowArray.length()).map {
            decodeWorkflowBackup(workflowArray.getJSONObject(it))
        }
        validateWorkflowsForPlans(imported, importedWorkflows)
        val existing = loadAll().getOrThrow()
        val existingIds = existing.map { it.id }.toSet()
        require(imported.none { it.id in existingIds }) { "A project with the same ID already exists. Nothing was imported." }
        require(existing.size + imported.size <= MAX_PLANS) { "Import would exceed the $MAX_PLANS project limit." }
        val existingWorkflowKeys = store.getKeysWithPrefixes(setOf("project_workflow_")).getOrThrow()
        require(importedWorkflows.none { "project_workflow_${it.projectId}" in existingWorkflowKeys }) {
            "A workflow with the same project ID already exists. Nothing was imported."
        }
        val combined = (imported + existing).sortedByDescending { it.createdAt }
        val values = linkedMapOf<String, String>()
        combined.forEach { values[key(it.id)] = encode(it) }
        importedWorkflows.forEach { values["project_workflow_${it.projectId}"] = encodeWorkflow(it) }
        values[INDEX_KEY] = JSONArray(combined.map { it.id }).toString()
        store.putAllAndRemove(values, emptySet()).getOrThrow()
        combined
    }

    private fun readWorkflowArray(root: JSONObject): JSONArray {
        if (!root.has("workflows")) return JSONArray() // Backward-compatible plans-only v1 backup.
        val value = root.get("workflows")
        require(value is JSONArray) { "Project backup workflows field must be an array." }
        return value
    }

    private fun validateWorkflowsForPlans(
        plans: List<ProjectPlan>,
        workflows: List<ProjectWorkflowSnapshot>
    ) {
        workflowStore.validateBackupSnapshots(workflows).getOrThrow()
        val byProject = plans.associateBy { it.id }
        workflows.forEach { snapshot ->
            val plan = byProject[snapshot.projectId]
                ?: error("Workflow backup references a project that is not included in this backup.")
            val milestoneIds = plan.milestones.map { it.id }.toSet()
            val completed = snapshot.completedMilestoneIds.toSet()
            val planCompleted = plan.milestones.filter { it.state == MilestoneState.DONE }.map { it.id }.toSet()
            require(snapshot.state == ProjectWorkflowState.IDLE || completed == planCompleted) {
                "Workflow checkpoints do not match the completed milestones in the project plan."
            }
            require(completed.all { it in milestoneIds } &&
                (snapshot.currentMilestoneId == null || snapshot.currentMilestoneId in milestoneIds)) {
                "Workflow backup references a milestone that does not exist in its project."
            }
            val current = snapshot.currentMilestoneId?.let { currentId ->
                plan.milestones.firstOrNull { it.id == currentId }
            }
            require(current == null || (current.id !in completed && current.dependsOn.all(completed::contains))) {
                "Workflow backup current milestone is inconsistent with its completed checkpoints."
            }
            val expectedCurrent = plan.milestones.firstOrNull {
                it.id !in completed && it.dependsOn.all(completed::contains)
            }
            require(snapshot.state == ProjectWorkflowState.IDLE ||
                snapshot.currentMilestoneId == expectedCurrent?.id) {
                "Workflow backup skips or misidentifies the next available milestone."
            }
            require(snapshot.state != ProjectWorkflowState.RUNNING || current != null) {
                "A running workflow must identify its next milestone."
            }
            require(snapshot.state != ProjectWorkflowState.COMPLETED || completed.containsAll(milestoneIds)) {
                "A completed workflow must include every project milestone checkpoint."
            }
        }
    }

    private fun decodeWorkflowBackup(json: JSONObject): ProjectWorkflowSnapshot {
        val completed = if (json.has("completed")) json.getJSONArray("completed") else JSONArray()
        require(completed.length() <= MAX_MILESTONES) { "Workflow backup contains too many completed milestones." }
        val completedIds = (0 until completed.length()).map { completed.getString(it) }
        val rawState = ProjectWorkflowState.valueOf(json.getString("state"))
        val wasRunning = rawState == ProjectWorkflowState.RUNNING
        val message = json.optString("message")
        require(message.length <= 1000) { "Workflow backup message is too long." }
        val revision = json.getLong("revision")
        require(revision in 1L until Long.MAX_VALUE) { "Workflow backup revision is invalid or exhausted." }
        return ProjectWorkflowSnapshot(
            projectId = json.getString("projectId"),
            state = if (wasRunning) ProjectWorkflowState.PAUSED else rawState,
            currentMilestoneId = json.optString("currentMilestoneId").takeIf { it.isNotBlank() && it != "null" },
            completedMilestoneIds = completedIds,
            updatedAt = json.getLong("updatedAt"),
            message = if (wasRunning) "Restored from backup in PAUSED state. Review the last checkpoint before resuming; no action was replayed."
                else message,
            revision = revision + if (wasRunning) 1L else 0L
        )
    }

    private fun encodeWorkflow(snapshot: ProjectWorkflowSnapshot): String = encodeWorkflowJson(snapshot).toString()

    private fun encodeWorkflowJson(snapshot: ProjectWorkflowSnapshot): JSONObject = JSONObject()
        .put("schema", 1)
        .put("projectId", snapshot.projectId)
        .put("state", snapshot.state.name)
        .put("currentMilestoneId", snapshot.currentMilestoneId ?: JSONObject.NULL)
        .put("completed", JSONArray(snapshot.completedMilestoneIds))
        .put("updatedAt", snapshot.updatedAt)
        .put("message", snapshot.message.take(1000))
        .put("revision", snapshot.revision)

    private fun readIndex(): List<String> {
        val raw = store.get(INDEX_KEY).getOrThrow()
        if (raw.isBlank()) return emptyList()
        val array = JSONArray(raw)
        require(array.length() <= MAX_PLANS) { "Project index exceeds the item limit." }
        val ids = (0 until array.length()).map { array.getString(it) }
        require(ids.all { ID_PATTERN.matches(it) }) { "Project index contains an invalid project ID; refusing to silently discard entries." }
        require(ids.distinct().size == ids.size) { "Project index contains duplicate IDs; refusing to merge ambiguous project records." }
        return ids
    }

    private fun validate(plan: ProjectPlan) {
        require(ID_PATTERN.matches(plan.id)) { "Invalid project ID." }
        require(plan.title.isNotBlank() && plan.title.length <= 160 && plan.title.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Project title is invalid." }
        require(plan.milestones.isNotEmpty() && plan.milestones.size <= MAX_MILESTONES) { "Project must contain 1-$MAX_MILESTONES milestones." }
        require(plan.createdAt > 0L) { "Project creation time is invalid." }
        val ids = plan.milestones.map { it.id }
        require(ids.distinct().size == ids.size && ids.all { it.matches(Regex("[A-Za-z0-9_-]{1,40}")) }) {
            "Milestone IDs must be unique and valid."
        }
        val milestonesById = plan.milestones.associateBy { it.id }
        plan.milestones.forEach { milestone ->
            require(milestone.title.isNotBlank() && milestone.title.length <= 160 &&
                milestone.title.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }) {
                "Milestone title contains invalid control characters."
            }
            require(milestone.note.length <= 500 && milestone.note.none {
                (it.isISOControl() && it !in charArrayOf('\n', '\r', '\t')) ||
                    Character.getType(it.code) == Character.FORMAT.toInt()
            }) { "Milestone note contains invalid control characters." }
            require(milestone.dependsOn.distinct().size == milestone.dependsOn.size) {
                "Milestone dependencies must not contain duplicates."
            }
            require(milestone.dependsOn.all { it in ids && it != milestone.id }) {
                "Milestone dependencies must reference another milestone in this project."
            }
            require(milestone.state != MilestoneState.DONE || milestone.dependsOn.all { dependencyId ->
                milestonesById[dependencyId]?.state == MilestoneState.DONE
            }) { "A completed milestone has an incomplete dependency." }
        }
        // A cyclic dependency graph can never reach a valid completed state.
        val byId = plan.milestones.associateBy { it.id }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(id: String) {
            if (id in visited) return
            require(visiting.add(id)) { "Milestone dependencies contain a cycle." }
            byId.getValue(id).dependsOn.forEach(::visit)
            visiting.remove(id)
            visited.add(id)
        }
        ids.forEach(::visit)
    }

    private fun encode(plan: ProjectPlan): String = JSONObject()
        .put("schemaVersion", 1)
        .put("id", plan.id)
        .put("title", plan.title)
        .put("createdAt", plan.createdAt)
        .put("milestones", JSONArray().apply {
            plan.milestones.forEach { milestone ->
                put(JSONObject()
                    .put("id", milestone.id)
                    .put("title", milestone.title)
                    .put("state", milestone.state.name)
                    .put("dependsOn", JSONArray(milestone.dependsOn))
                    .put("note", milestone.note.take(500)))
            }
        }).toString()

    private fun decode(raw: String): ProjectPlan {
        val json = JSONObject(raw)
        require(json.optInt("schemaVersion") == 1) { "Unsupported project plan version." }
        val array = json.getJSONArray("milestones")
        require(array.length() in 1..MAX_MILESTONES)
        val milestones = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            // Unknown states indicate a newer/corrupt record; never silently reset progress to TODO.
            val state = MilestoneState.valueOf(item.getString("state"))
            val deps = item.optJSONArray("dependsOn") ?: JSONArray()
            val note = item.optString("note")
            require(note.length <= 500) { "Milestone note exceeds the supported size limit." }
            ProjectMilestone(
                id = item.getString("id"),
                title = item.getString("title"),
                state = state,
                dependsOn = (0 until deps.length()).map { deps.getString(it) },
                note = note
            )
        }
        return ProjectPlan(
            id = json.getString("id"),
            title = json.getString("title"),
            milestones = milestones,
            createdAt = json.getLong("createdAt")
        ).also(::validate)
    }

    private fun key(id: String) = "project_plan_$id"

    companion object {
        private const val INDEX_KEY = "project_plan_index_v1"
        private const val MAX_PLANS = 20
        private const val MAX_MILESTONES = 30
        private const val BACKUP_VERSION = 2
        private const val MAX_BACKUP_CHARS = 1_000_000
        private val ID_PATTERN = Regex("p-[A-Za-z0-9_-]{1,48}")
    }
}
