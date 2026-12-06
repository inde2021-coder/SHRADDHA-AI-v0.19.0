package `in`.shraddha.ai.future

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Notification action that cancels only the exact persisted background task it belongs to. */
class BackgroundTaskCancelReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_SCHEDULER_TASK_ID = "shraddha_background_scheduler_task_id"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val taskId = intent?.getStringExtra(EXTRA_SCHEDULER_TASK_ID)
            ?.takeIf { it.length <= 40 }
            ?: return
        val workId = BackgroundTaskQueue.workIdFromSchedulerTaskId(taskId) ?: return
        val pending = goAsync()
        Thread({
            try {
                BackgroundTaskQueue.cancel(context.applicationContext, workId)
            } finally {
                pending.finish()
            }
        }, "Shraddha-BackgroundTaskCancel").start()
    }
}
