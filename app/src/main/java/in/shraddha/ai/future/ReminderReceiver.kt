package `in`.shraddha.ai.future

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.Calendar

/**
 * Gives every task reminder a collision-free PendingIntent identity.
 * The legacy request-code-only identity is cancelled during migration.
 */
object ReminderAlarmScheduler {
    fun schedule(context: Context, taskId: Long, dueAt: Long, title: String, note: String) {
        require(taskId > 0L && dueAt > 0L) { "Reminder identity and due time must be positive." }
        val pending = pendingIntent(context, taskId, title, note)
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pending)
    }

    internal fun pendingIntent(context: Context, taskId: Long, title: String, note: String): PendingIntent {
        require(taskId > 0L) { "Reminder identity must be positive." }
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            data = Uri.parse("shraddha-ai://reminder/$taskId")
            putExtra("title", title.take(100))
            putExtra("note", note.take(500))
        }
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun cancel(context: Context, taskId: Long) {
        if (taskId <= 0L) return
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Remove alarms created by older releases before removing the URI-keyed identity.
        val legacy = PendingIntent.getBroadcast(
            context, taskId.hashCode(), Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarm.cancel(legacy)
        legacy.cancel()
        val current = pendingIntent(context, taskId, "", "")
        alarm.cancel(current)
        current.cancel()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title")?.take(100)?.ifBlank { "Shraddha AI reminder" } ?: "Shraddha AI reminder"
        val note = intent.getStringExtra("note")?.take(500).orEmpty()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel("shraddha_reminders", "Shraddha reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(context, "shraddha_reminders")
            .setSmallIcon(context.applicationInfo.icon)
            .setContentTitle(title).setContentText(note).setStyle(NotificationCompat.BigTextStyle().bigText(note))
            .setAutoCancel(true).build()
        manager.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
    }
}


/** Restores pending local reminders after Android restarts and package updates. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        restore(context)
    }

    companion object {
        /** Rebuilds pending task alarms after reboot, package update, or encrypted backup restore. */
        /** Best-effort entry point for Android lifecycle broadcasts. */
        fun restore(context: Context) {
            runCatching { restoreInternal(context, waitForWorkCancellation = false) }
        }

        /** Strict variant used by backup restore so alarm failures trigger rollback. */
        fun restoreOrThrow(context: Context) {
            restoreInternal(context, waitForWorkCancellation = true)
        }

        private fun restoreInternal(context: Context, waitForWorkCancellation: Boolean) {
            val preferences = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
            val raw = preferences.getString("tasks", "[]") ?: "[]"
            val tasks = org.json.JSONArray(raw)
            val seenTaskIds = hashSetOf<Long>()
            // Validate the complete planner snapshot before changing WorkManager or any alarm.
            val taskRecords = (0 until tasks.length()).map { index ->
                tasks.getJSONObject(index).also { task ->
                    val taskId = task.optLong("id")
                    val dueAt = task.optLong("dueAt", 0L)
                    require(taskId > 0L && seenTaskIds.add(taskId) && dueAt > 0L) {
                        "Reminder contains an invalid or duplicate task ID or due time."
                    }
                }
            }
            // Remove stale one-time/periodic research work. The single 08:00 briefing alarm
            // will enqueue the opted-in research worker on its next run.
            val cancellation = WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(DailyBriefingResearchWorker.UNIQUE_WORK)
            if (waitForWorkCancellation) cancellation.result.get()
            if (preferences.getBoolean("daily_briefing_enabled", false)) DailyBriefingReceiver.scheduleNext(context)
            else DailyBriefingReceiver.cancel(context)
            val now = System.currentTimeMillis()
            taskRecords.forEach { task ->
                val taskId = task.getLong("id")
                val dueAt = task.optLong("dueAt", 0L)
                ReminderAlarmScheduler.cancel(context, taskId)
                if (task.optBoolean("done") || dueAt <= now) return@forEach
                ReminderAlarmScheduler.schedule(
                    context,
                    taskId,
                    dueAt,
                    task.optString("title", "Shraddha AI reminder"),
                    task.optString("note", "Your scheduled task is due.").ifBlank { "Your scheduled task is due." }
                )
            }
        }
    }
}


/** Posts a concise, local daily plan and schedules the next morning automatically. */
class DailyBriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("daily_briefing_enabled", false)) return
        val now = Calendar.getInstance()
        val today = mutableListOf<String>()
        val overdue = mutableListOf<String>()
        runCatching {
            val tasks = org.json.JSONArray(prefs.getString("tasks", "[]") ?: "[]")
            for (i in 0 until tasks.length()) {
                val task = tasks.getJSONObject(i)
                if (task.optBoolean("done")) continue
                val dueAt = task.optLong("dueAt")
                val due = Calendar.getInstance().apply { timeInMillis = dueAt }
                val isToday = due.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                    due.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
                if (isToday) today.add(task.optString("title").take(70))
                else if (dueAt < now.timeInMillis) overdue.add(task.optString("title").take(70))
            }
        }
        val lines = mutableListOf<String>()
        if (overdue.isNotEmpty()) lines.add("Overdue: " + overdue.take(3).joinToString(", "))
        if (today.isNotEmpty()) lines.add("Today: " + today.take(4).joinToString(", "))
        if (lines.isEmpty()) lines.add("No pending tasks due today. Take a moment to plan your priorities.")
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("shraddha_daily_briefing", "Daily briefing", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val body = lines.joinToString("\n")
        val appName = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
            .getString("assistant_name", "Shraddha AI")?.trim()?.take(60)?.ifBlank { "Shraddha AI" } ?: "Shraddha AI"
        val notification = NotificationCompat.Builder(context, "shraddha_daily_briefing")
            .setSmallIcon(context.applicationInfo.icon)
            .setContentTitle("$appName • Good morning")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        manager.notify(81008, notification)
        val researchEnabled = prefs.getBoolean(DailyBriefingResearchWorker.KEY_ENABLED, false)
        val topics = prefs.getString(DailyBriefingResearchWorker.KEY_SAVED_TOPICS, "").orEmpty().trim()
        if (researchEnabled && topics.isNotBlank()) {
            val request = OneTimeWorkRequestBuilder<DailyBriefingResearchWorker>()
                .setInputData(workDataOf(DailyBriefingResearchWorker.KEY_TOPICS to topics))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(DailyBriefingResearchWorker.UNIQUE_WORK)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                DailyBriefingResearchWorker.UNIQUE_WORK, ExistingWorkPolicy.REPLACE, request
            )
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(DailyBriefingResearchWorker.UNIQUE_WORK)
        }
        scheduleNext(context)
    }

    companion object {
        private const val REQUEST_CODE = 81008
        fun cancel(context: Context) {
            val pending = PendingIntent.getBroadcast(
                context, REQUEST_CODE, Intent(context, DailyBriefingReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
            pending.cancel()
        }

        fun scheduleNext(context: Context) {
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val pending = PendingIntent.getBroadcast(
                context, REQUEST_CODE, Intent(context, DailyBriefingReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pending)
        }
    }
}
