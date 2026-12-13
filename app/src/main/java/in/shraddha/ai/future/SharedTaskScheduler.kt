package `in`.shraddha.ai.future

/**
 * In-memory scheduling core shared by single tasks and task batches.
 *
 * Priority is ascending (1 is highest). A task is claimable only after every dependency
 * succeeds. The caller owns durable persistence and must restore a validated snapshot after
 * process death; this class deliberately does not pretend to provide persistence.
 */
class SharedTaskScheduler(
    private val maxParallel: Int = 1,
    private val onChanged: ((List<Snapshot>) -> Unit)? = null
) {
    enum class State { PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED }

    data class Task(
        val id: String,
        val title: String,
        val dependsOn: Set<String> = emptySet(),
        val priority: Int = 3,
        val payload: String = ""
    )

    data class Snapshot(
        val task: Task,
        val state: State,
        val submittedOrder: Long,
        val error: String? = null,
        /** Durable count of times an adapter has claimed this task; survives process death. */
        val executionAttempts: Int = 0
    )

    private val entries = linkedMapOf<String, Snapshot>()
    private var sequence = 0L

    init {
        require(maxParallel in 1..64) { "maxParallel must be between 1 and 64" }
    }

    /** Submit one independent task or a complete dependency-linked batch atomically. */
    @Synchronized
    fun submitAll(tasks: List<Task>): List<Snapshot> {
        require(tasks.isNotEmpty() && tasks.size <= MAX_BATCH) { "Batch must contain 1-$MAX_BATCH tasks" }
        val incomingIds = tasks.map { it.id }
        require(incomingIds.distinct().size == incomingIds.size) { "Duplicate task ID in batch" }
        require(incomingIds.none { entries.containsKey(it) }) { "Task ID already exists" }

        tasks.forEach { task ->
            require(task.id.matches(ID_PATTERN)) { "Invalid task ID: ${task.id}" }
            require(task.title.isNotBlank() && task.title.length <= 160) { "Task title must contain 1-160 characters" }
            require(task.priority in 1..5) { "Priority must be between 1 (highest) and 5 (lowest)" }
            require(task.dependsOn.size <= MAX_DEPENDENCIES) { "Too many dependencies" }
            require(task.id !in task.dependsOn) { "A task cannot depend on itself" }
            require(task.payload.length <= MAX_PAYLOAD_CHARS) { "Task payload is too large" }
        }

        val allIds = entries.keys + incomingIds
        tasks.forEach { task ->
            require(task.dependsOn.all { it in allIds }) { "Unknown dependency for task ${task.id}" }
        }
        validateAcyclic(tasks)

        // Keep the encrypted snapshot bounded over long-running use. Completed history is
        // retained for recent UI/debug context, while dependency ancestors remain available.
        pruneTerminal(protectedRoots = tasks.flatMap { it.dependsOn }.toSet())
        require(entries.size + tasks.size <= MAX_BATCH) {
            "Main Brain task history is full; finish or clear unresolved tasks before queuing more work"
        }
        // SharedPreferences is the durable encrypted snapshot backend. Bound the aggregate
        // payload, not just each task, so a large queue cannot exceed its practical storage
        // budget and make every subsequent scheduler mutation fail.
        val aggregateChars = entries.values.sumOf { it.task.id.length + it.task.title.length + it.task.payload.length } +
            tasks.sumOf { it.id.length + it.title.length + it.payload.length }
        require(aggregateChars <= MAX_TOTAL_TASK_CHARS) {
            "Offline task queue storage limit reached; complete or clear older tasks before adding more."
        }

        val created = tasks.map { task ->
            Snapshot(task, State.PENDING, ++sequence).also { entries[task.id] = it }
        }
        notifyChanged()
        return created
    }

    /** Claim up to the configured capacity in priority/FIFO order. */
    @Synchronized
    fun claimReady(): List<Snapshot> {
        val running = entries.values.count { it.state == State.RUNNING }
        val slots = (maxParallel - running).coerceAtLeast(0)
        if (slots == 0) return emptyList()

        val ready = entries.values
            .filter { item ->
                item.state == State.PENDING &&
                    item.task.dependsOn.all { dependency -> entries[dependency]?.state == State.SUCCEEDED }
            }
            .sortedWith(compareBy<Snapshot> { it.task.priority }.thenBy { it.submittedOrder })
            .take(slots)

        val claimed = ready.map { item ->
            item.copy(state = State.RUNNING, executionAttempts = item.executionAttempts + 1).also { entries[item.task.id] = it }
        }
        if (claimed.isNotEmpty()) notifyChanged()
        return claimed
    }

    /** Claim one exact task when its dependencies and shared capacity permit execution. */
    @Synchronized
    fun claimSpecific(taskId: String): Snapshot? {
        val current = entries[taskId] ?: return null
        if (current.state != State.PENDING) return null
        if (entries.values.count { it.state == State.RUNNING } >= maxParallel) return null
        val nextReady = entries.values.filter { item ->
            item.state == State.PENDING &&
                item.task.dependsOn.all { dependency -> entries[dependency]?.state == State.SUCCEEDED }
        }.minWithOrNull(compareBy<Snapshot> { it.task.priority }.thenBy { it.submittedOrder })
        if (nextReady?.task?.id != taskId) return null
        return current.copy(state = State.RUNNING, executionAttempts = current.executionAttempts + 1).also {
            entries[taskId] = it
            notifyChanged()
        }
    }

    /** Claim the next ready task matching an adapter's task type. */
    @Synchronized
    fun claimReadyMatching(predicate: (Snapshot) -> Boolean): List<Snapshot> {
        val running = entries.values.count { it.state == State.RUNNING }
        val slots = (maxParallel - running).coerceAtLeast(0)
        if (slots == 0) return emptyList()
        val nextReady = entries.values
            .asSequence()
            .filter { item ->
                item.state == State.PENDING &&
                    item.task.dependsOn.all { dependency -> entries[dependency]?.state == State.SUCCEEDED }
            }
            .sortedWith(compareBy<Snapshot> { it.task.priority }.thenBy { it.submittedOrder })
            // Filter by adapter before selecting. Otherwise an unrelated adapter's
            // highest-priority task can block every task belonging to this adapter.
            .firstOrNull(predicate)
        if (nextReady == null) return emptyList()
        val claimed = listOf(nextReady).take(slots).map { item ->
            item.copy(state = State.RUNNING, executionAttempts = item.executionAttempts + 1).also { entries[item.task.id] = it }
        }
        if (claimed.isNotEmpty()) notifyChanged()
        return claimed
    }

    /** Completes a process-interrupted task only after its adapter proves the last action. */
    @Synchronized
    fun completeInterrupted(taskId: String, verified: Boolean): Snapshot {
        require(verified) { "Interrupted tasks require explicit verified completion evidence" }
        val current = requireTask(taskId)
        require(current.state == State.FAILED &&
            current.error?.startsWith("Process stopped during execution; action was not replayed.") == true) {
            "Only an interrupted failed task can be completed through recovery"
        }
        return current.copy(state = State.SUCCEEDED, error = null).also {
            entries[taskId] = it
            notifyChanged()
        }
    }

    @Synchronized
    fun complete(taskId: String): Snapshot = transition(taskId, State.SUCCEEDED, null)

    @Synchronized
    fun fail(taskId: String, reason: String): Snapshot {
        require(reason.isNotBlank()) { "Failure reason is required" }
        return transition(taskId, State.FAILED, reason.take(500))
    }

    /** Fail a task that was persisted before its adapter claimed it; never auto-execute it. */
    @Synchronized
    fun failPending(taskId: String, reason: String): Snapshot {
        require(reason.isNotBlank()) { "Failure reason is required" }
        val current = requireTask(taskId)
        require(current.state == State.PENDING) { "Only pending tasks can be failed before claim" }
        val failed = current.copy(state = State.FAILED, error = reason.take(500))
        entries[taskId] = failed
        propagateFailedDependencies()
        notifyChanged()
        return failed
    }

    /** Cancellation is explicit; running work must also be stopped by its execution adapter. */
    @Synchronized
    fun cancel(taskId: String): Snapshot {
        val current = requireTask(taskId)
        require(current.state == State.PENDING || current.state == State.RUNNING) { "Only pending or running tasks can be cancelled" }
        val cancelled = current.copy(state = State.CANCELLED)
        entries[taskId] = cancelled
        propagateFailedDependencies()
        notifyChanged()
        return cancelled
    }

    /**
     * Re-queues only an interrupted task explicitly recognized by its adapter as retry-safe.
     * Device actions and unknown task types remain FAILED and are never replayed.
     */
    @Synchronized
    fun requeueInterrupted(taskId: String, isRetrySafe: (Task) -> Boolean): Snapshot? {
        val current = entries[taskId] ?: return null
        val interrupted = current.state == State.FAILED &&
            current.error?.startsWith("Process stopped during execution; action was not replayed.") == true
        if (!interrupted || !isRetrySafe(current.task)) return null
        return current.copy(state = State.PENDING, error = null).also {
            entries[taskId] = it
            notifyChanged()
        }
    }

    @Synchronized
    fun get(taskId: String): Snapshot? = entries[taskId]

    @Synchronized
    fun snapshot(): List<Snapshot> = entries.values.sortedBy { it.submittedOrder }

    @Synchronized
    fun availableSlots(): Int =
        (maxParallel - entries.values.count { it.state == State.RUNNING }).coerceAtLeast(0)

    /** Restores a validated durable snapshot. RUNNING items are made FAILED, never replayed. */
    @Synchronized
    fun restore(saved: List<Snapshot>) {
        require(saved.size <= MAX_BATCH) { "Persisted scheduler snapshot exceeds the batch limit" }
        require(saved.map { it.task.id }.distinct().size == saved.size) { "Persisted scheduler has duplicate task IDs" }
        require(saved.all { it.submittedOrder > 0L } &&
            saved.map { it.submittedOrder }.distinct().size == saved.size) {
            "Persisted scheduler has invalid or duplicate submission order values"
        }
        require(saved.all { it.error == null || it.error.length <= 500 }) {
            "Persisted scheduler error text exceeds its limit"
        }
        require(saved.all { it.executionAttempts in 0..1_000 }) {
            "Persisted scheduler execution-attempt count is invalid"
        }
        val validator = SharedTaskScheduler(maxParallel)
        if (saved.isNotEmpty()) validator.submitAll(saved.sortedBy { it.submittedOrder }.map { it.task })
        entries.clear()
        sequence = 0L
        saved.sortedBy { it.submittedOrder }.forEach { item ->
            val safe = if (item.state == State.RUNNING) item.copy(
                state = State.FAILED,
                error = "Process stopped during execution; action was not replayed. Review and enqueue again."
            ) else item
            entries[safe.task.id] = safe
            sequence = maxOf(sequence, safe.submittedOrder)
        }
        propagateFailedDependencies()
        notifyChanged()
    }

    private fun pruneTerminal(protectedRoots: Set<String>) {
        val protected = mutableSetOf<String>()
        fun protectWithAncestors(taskId: String) {
            if (!protected.add(taskId)) return
            entries[taskId]?.task?.dependsOn?.forEach(::protectWithAncestors)
        }

        entries.values
            .filter { it.state == State.PENDING || it.state == State.RUNNING }
            .forEach { protectWithAncestors(it.task.id) }
        protectedRoots.forEach(::protectWithAncestors)

        val terminal = entries.values.filter {
            it.state == State.SUCCEEDED || it.state == State.FAILED || it.state == State.CANCELLED
        }
        val recentIds = terminal.sortedByDescending { it.submittedOrder }
            .take(MAX_RETAINED_TERMINAL)
            .map { it.task.id }
            .toSet()
        val keepIds = protected + recentIds
        val removableIds = terminal.asSequence()
            .map { it.task.id }
            .filter { it !in keepIds }
            .toList()
        if (removableIds.isNotEmpty()) {
            removableIds.forEach(entries::remove)
            notifyChanged()
        }
    }

    private fun notifyChanged() {
        onChanged?.invoke(entries.values.sortedBy { it.submittedOrder })
    }

    private fun transition(taskId: String, next: State, error: String?): Snapshot {
        val current = requireTask(taskId)
        require(current.state == State.RUNNING) { "Only a running task can finish" }
        val updated = current.copy(state = next, error = error)
        entries[taskId] = updated
        if (next == State.FAILED) propagateFailedDependencies()
        notifyChanged()
        return updated
    }

    /** Fail every queued descendant immediately when a dependency fails or is cancelled. */
    private fun propagateFailedDependencies() {
        var changed: Boolean
        do {
            changed = false
            entries.values.toList().forEach { item ->
                if (item.state == State.PENDING && item.task.dependsOn.any { dependency ->
                        entries[dependency]?.state == State.FAILED ||
                            entries[dependency]?.state == State.CANCELLED
                    }) {
                    entries[item.task.id] = item.copy(
                        state = State.FAILED,
                        error = "A dependency did not complete; this task was not executed."
                    )
                    changed = true
                }
            }
        } while (changed)
    }

    private fun requireTask(taskId: String): Snapshot =
        entries[taskId] ?: throw IllegalArgumentException("Unknown task: $taskId")

    private fun validateAcyclic(incoming: List<Task>) {
        val graph = entries.values.associate { it.task.id to it.task.dependsOn }.toMutableMap()
        incoming.forEach { graph[it.id] = it.dependsOn }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()

        fun visit(id: String) {
            if (id in visited) return
            require(visiting.add(id)) { "Task dependency cycle detected at $id" }
            graph[id].orEmpty().forEach(::visit)
            visiting.remove(id)
            visited.add(id)
        }
        graph.keys.forEach(::visit)
    }

    companion object {
        private const val MAX_BATCH = 10_000
        private const val MAX_RETAINED_TERMINAL = 500
        private const val MAX_DEPENDENCIES = 256
        private const val MAX_PAYLOAD_CHARS = 32_000
        private const val MAX_TOTAL_TASK_CHARS = 400_000
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
