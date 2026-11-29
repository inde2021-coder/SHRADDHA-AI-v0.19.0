package `in`.shraddha.ai.future

import android.content.Context
import androidx.work.WorkManager
import org.json.JSONObject

/**
 * Process-wide scheduler shared by the foreground Operator and WorkManager adapters.
 * The encrypted store restores pending work after process death; interrupted side effects
 * are failed closed and only provider-only council tasks may be automatically re-queued.
 */
object MainBrainSchedulerRuntime {
    @Volatile private var scheduler: SharedTaskScheduler? = null
    @Volatile private var persistenceFailure: Throwable? = null

    /**
     * Replaces an already-live in-memory scheduler after portable restore. WorkManager jobs
     * from the previous queue are cancelled first so a stale worker cannot continue against
     * restored records. Rollback may explicitly re-enqueue only provider-only council work.
     */
    fun reloadFromStore(context: Context, resumeSafeCouncil: Boolean = false) = synchronized(this) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext)
            .cancelAllWorkByTag(BackgroundTaskQueue.TAG).result.get()
        val current = scheduler ?: return@synchronized
        val store = MainBrainSchedulerStore(appContext)
        current.restore(store.load())
        current.snapshot()
            .filter { it.state == SharedTaskScheduler.State.PENDING }
            .forEach { item ->
                val kind = runCatching { JSONObject(item.task.payload).optString("kind") }.getOrDefault("")
                if (kind in setOf("voice_tool", "form_extraction", "website_forge", "learned_workflow")) {
                    current.failPending(
                        item.task.id,
                        "Queue restored locally after a failed backup operation; task was not replayed. Start it again explicitly."
                    )
                }
            }
        if (resumeSafeCouncil) BackgroundTaskQueue.recoverPersistedTasks(appContext, current)
    }

    fun get(context: Context): SharedTaskScheduler = synchronized(this) {
        persistenceFailure?.let { error ->
            throw IllegalStateException(
                "Main Brain scheduler persistence failed; this process is locked against further task execution until restart and recovery.",
                error
            )
        }
        scheduler ?: run {
            val appContext = context.applicationContext
            val store = MainBrainSchedulerStore(appContext)
            SharedTaskScheduler(1) { snapshots ->
                try {
                    store.save(snapshots)
                } catch (error: Exception) {
                    persistenceFailure = error
                    throw error
                }
            }.also { created ->
                store.load().takeIf { it.isNotEmpty() }?.let(created::restore)

                // These adapters are synchronous/foreground-only. If the process died
                // before claim, there is no WorkManager worker to recover them.
                created.snapshot()
                    .filter { it.state == SharedTaskScheduler.State.PENDING }
                    .forEach { item ->
                        val kind = runCatching { JSONObject(item.task.payload).optString("kind") }
                            .getOrDefault("")
                        if (kind in setOf("voice_tool", "form_extraction", "website_forge", "learned_workflow")) {
                            created.failPending(
                                item.task.id,
                                "Process stopped before adapter claim; task was not replayed. Start it again explicitly."
                            )
                        }
                    }

                // Repair the commit gap between encrypted scheduler persistence and
                // WorkManager enqueue. Only the provider-only council adapter is retry-safe.
                BackgroundTaskQueue.recoverPersistedTasks(appContext, created)
                scheduler = created
            }
        }
    }
}
