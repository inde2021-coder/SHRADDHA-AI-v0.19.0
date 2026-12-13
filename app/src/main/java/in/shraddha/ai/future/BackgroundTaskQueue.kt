package `in`.shraddha.ai.future

import java.util.Locale

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Persistent, network-aware queue for user-requested multi-agent work. */
object BackgroundTaskQueue {
    const val TAG = "shraddha-background-agent"
    const val KEY_MAIN_BRAIN_TASK = "main_brain_task"
    const val KEY_SCHEDULER_TASK_ID = "scheduler_task_id"
    const val KEY_GOAL = "goal"
    const val KEY_PROVIDER = "provider"
    const val KEY_LANGUAGE = "language"
    const val KEY_SPECIALIST_COUNT = "specialist_count"
    const val KEY_MAX_PROVIDER_CALLS = "max_provider_calls"
    const val KEY_MAX_CALLS_PER_PROVIDER = "max_calls_per_provider"
    const val KEY_MAX_DURATION_MS = "max_duration_ms"
    const val KEY_MAX_OUTPUT_CHARS = "max_output_chars"
    const val KEY_PROGRESS_ROLE = "progress_role"
    const val KEY_PROGRESS_INDEX = "progress_index"
    const val KEY_PROGRESS_TOTAL = "progress_total"
    const val KEY_FINAL_REPORT = "final_report"
    const val KEY_ERROR = "error"

    private const val UNIQUE_WORK_PREFIX = "shraddha-agent-"
    private const val LOG_TAG = "OfflineTaskHandoff"
    private val SUPPORTED_OUTPUT_LANGUAGES = setOf("AUTO", "HI", "EN", "MR", "SA")

    fun enqueue(
        context: Context,
        goal: String,
        provider: String,
        language: String = "AUTO",
        specialistCount: Int = 3,
        budget: CouncilExecutionBudget = CouncilExecutionBudget()
    ): UUID = MainBrain.enqueueBackgroundCouncil(context, goal, provider, language, specialistCount, budget)

    internal fun enqueueFromMainBrain(
        context: Context,
        goal: String,
        provider: String,
        language: String = "AUTO",
        specialistCount: Int = 3,
        budget: CouncilExecutionBudget = CouncilExecutionBudget()
    ): UUID {
        val cleanGoal = goal.trim()
        val cleanLanguage = normalizeOutputLanguage(language)
        require(cleanGoal.isNotBlank() && cleanGoal.length <= 2000) { "Task must contain 1-2000 characters" }
        require(specialistCount in 1..5) { "Choose between one and five specialist agents" }
        require(budget.maxProviderCalls in (specialistCount + 4)..9) { "Provider-call budget must cover every council stage." }
        require(budget.maxCallsPerProvider in 1..9) { "Per-provider call budget must be between one and nine." }
        require(budget.maxDurationMs in 10_000..600_000) { "Council time budget must be between 10 seconds and 10 minutes." }
        require(budget.maxOutputCharactersPerStage in 1_000..9_000) { "Stage output limit must be between 1,000 and 9,000 characters." }
        val providers = provider.split(',').map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotBlank() }.distinct()
        require(providers.isNotEmpty() && providers.size <= 5 && providers.all {
            it in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
        }) { "Choose between one and five supported AI providers (comma-separated)" }

        val workId = UUID.randomUUID()
        val schedulerTaskId = schedulerTaskId(workId)
        val scheduler = MainBrainSchedulerRuntime.get(context.applicationContext)
        scheduler.submitAll(listOf(
            SharedTaskScheduler.Task(
                id = schedulerTaskId,
                title = cleanGoal.take(160),
                priority = 5,
                payload = JSONObject().put("kind", "background_council")
                    .put(KEY_GOAL, cleanGoal)
                    .put(KEY_PROVIDER, providers.joinToString(","))
                    .put(KEY_LANGUAGE, cleanLanguage)
                    .put(KEY_SPECIALIST_COUNT, specialistCount)
                    .put(KEY_MAX_PROVIDER_CALLS, budget.maxProviderCalls)
                    .put(KEY_MAX_CALLS_PER_PROVIDER, budget.maxCallsPerProvider)
                    .put(KEY_MAX_DURATION_MS, budget.maxDurationMs)
                    .put(KEY_MAX_OUTPUT_CHARS, budget.maxOutputCharactersPerStage).toString()
            )
        ))
        try {
            enqueuePersistedTask(context.applicationContext, schedulerTaskId)
        } catch (error: Exception) {
            runCatching { scheduler.cancel(schedulerTaskId) }
            throw error
        }
        return workId
    }

    /**
     * Repairs the small crash window between committing the encrypted scheduler snapshot
     * and committing WorkManager's request. Safe council tasks may be resumed; device-action
     * tasks are deliberately excluded and must never be replayed by this adapter.
     */
    internal fun recoverPersistedTasks(context: Context, scheduler: SharedTaskScheduler) {
        val appContext = context.applicationContext
        scheduler.snapshot()
            .filter { snapshot ->
                runCatching { JSONObject(snapshot.task.payload).optString("kind") == "background_council" }
                    .getOrDefault(false)
            }
            .forEach { snapshot ->
                val eligible = when (snapshot.state) {
                    SharedTaskScheduler.State.PENDING -> true
                    SharedTaskScheduler.State.FAILED -> scheduler.requeueInterrupted(snapshot.task.id) { task ->
                        runCatching { JSONObject(task.payload).optString("kind") == "background_council" }
                            .getOrDefault(false)
                    } != null
                    else -> false
                }
                if (!eligible) return@forEach

                if (!isValidSchedulerTaskId(snapshot.task.id)) {
                    runCatching {
                        scheduler.failPending(
                            snapshot.task.id,
                            "Saved offline handoff has an invalid recovery identifier; it was not executed."
                        )
                    }
                    Log.e(LOG_TAG, "Skipped background task with invalid recovery ID: ${snapshot.task.id}")
                    return@forEach
                }
                try {
                    enqueuePersistedTask(appContext, snapshot.task.id)
                } catch (error: Exception) {
                    // Leave the task pending. The next app start will retry scheduling it;
                    // never discard the encrypted task merely because WorkManager is busy.
                    Log.e(LOG_TAG, "Could not restore queued task ${snapshot.task.id}", error)
                }
            }
    }

    private fun enqueuePersistedTask(context: Context, schedulerTaskId: String) {
        val request = buildRequest(schedulerTaskId)
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueWorkName(schedulerTaskId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    private fun buildRequest(schedulerTaskId: String): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<BackgroundAgentWorker>()
            // Keep WorkManager's internal request UUID fresh. The durable public identity
            // is the unique-work name derived from schedulerTaskId; reusing a completed
            // WorkRequest UUID can collide with WorkManager's retained WorkSpec row.
            .setInputData(workDataOf(
                KEY_MAIN_BRAIN_TASK to true,
                KEY_SCHEDULER_TASK_ID to schedulerTaskId
            ))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS
            )
            .addTag(TAG)
            .build()

    internal fun normalizeOutputLanguage(language: String): String {
        val normalized = language.trim().uppercase(java.util.Locale.ROOT)
        require(normalized in SUPPORTED_OUTPUT_LANGUAGES) {
            "Output language must be AUTO, HI, EN, MR or SA."
        }
        return normalized
    }

    internal fun schedulerTaskId(workId: UUID): String =
        "bg_" + workId.toString().replace("-", "")

    fun uniqueWorkName(id: UUID): String = UNIQUE_WORK_PREFIX + id.toString()

    private fun uniqueWorkName(taskId: String): String =
        UNIQUE_WORK_PREFIX + (workIdFromSchedulerTaskId(taskId)?.toString()
            ?: error("Invalid persisted background task identifier"))

    private fun isValidSchedulerTaskId(taskId: String): Boolean = workIdFromSchedulerTaskId(taskId) != null

    internal fun workIdFromSchedulerTaskId(taskId: String): UUID? {
        if (!taskId.startsWith("bg_")) return null
        val compact = taskId.removePrefix("bg_")
        if (!compact.matches(Regex("[0-9a-fA-F]{32}"))) return null
        val canonical = compact.substring(0, 8) + "-" +
            compact.substring(8, 12) + "-" + compact.substring(12, 16) + "-" +
            compact.substring(16, 20) + "-" + compact.substring(20, 32)
        return runCatching { UUID.fromString(canonical) }.getOrNull()
    }

    /** Cancel every queued/running background council task for a privacy emergency stop. */
    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        runCatching { WorkManager.getInstance(appContext).cancelAllWorkByTag(TAG) }
            .onFailure { error -> Log.e(LOG_TAG, "WorkManager cancellation failed during privacy stop", error) }
        runCatching { MainBrainSchedulerRuntime.get(appContext) }
            .onSuccess { scheduler ->
                scheduler.snapshot()
                    .filter { snapshot ->
                        snapshot.state == SharedTaskScheduler.State.PENDING ||
                            snapshot.state == SharedTaskScheduler.State.RUNNING
                    }
                    .filter { snapshot ->
                        runCatching { JSONObject(snapshot.task.payload).optString("kind") == "background_council" }
                            .getOrDefault(false)
                    }
                    .forEach { snapshot ->
                        val current = scheduler.get(snapshot.task.id)
                        if (current?.state == SharedTaskScheduler.State.PENDING ||
                            current?.state == SharedTaskScheduler.State.RUNNING) {
                            runCatching { scheduler.cancel(snapshot.task.id) }
                                .onFailure { error -> Log.w(LOG_TAG, "Emergency cancellation raced for ${snapshot.task.id}", error) }
                        }
                    }
            }
            .onFailure { error -> Log.e(LOG_TAG, "Could not update background task state during emergency stop", error) }
    }

    fun cancel(context: Context, id: UUID) {
        val taskId = schedulerTaskId(id)
        runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueWorkName(taskId)) }
            .onFailure { error -> Log.w(LOG_TAG, "WorkManager cancellation failed for $taskId", error) }
        val scheduler = runCatching {
            MainBrainSchedulerRuntime.get(context.applicationContext)
        }.getOrElse { error ->
            Log.e(LOG_TAG, "WorkManager cancellation was requested, but scheduler state could not be updated for $taskId", error)
            return
        }
        val state = scheduler.get(taskId)?.state
        if (state == SharedTaskScheduler.State.PENDING || state == SharedTaskScheduler.State.RUNNING) {
            runCatching { scheduler.cancel(taskId) }
                .onFailure { error ->
                    // WorkManager cancellation can race the worker's final state commit.
                    // Preserve the authoritative terminal state instead of crashing the UI.
                    Log.w(LOG_TAG, "Task cancellation raced with a terminal state for $taskId", error)
                }
        }
    }
}
