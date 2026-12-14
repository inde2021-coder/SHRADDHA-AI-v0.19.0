package `in`.shraddha.ai.future

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()

class ReminderRestoreInstrumentedTest {
    @Test
    fun reminderPendingIntentIdentityDoesNotCollideForLongIdsWithSameLegacyHash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstId = 1L
        val secondId = 4_294_967_296L
        assertTrue(firstId.hashCode() == secondId.hashCode())
        val first = ReminderAlarmScheduler.pendingIntent(context, firstId, "First", "")
        val second = ReminderAlarmScheduler.pendingIntent(context, secondId, "Second", "")
        try {
            assertNotEquals("URI-keyed reminder PendingIntents must remain distinct", first, second)
        } finally {
            first.cancel()
            second.cancel()
        }
    }

    @Test
    fun strictRestoreRejectsDuplicateTaskIdsBeforeSchedulingAmbiguousAlarms() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val old = prefs.all.toMap()
        try {
            val duplicateTasks = org.json.JSONArray()
                .put(org.json.JSONObject().put("id", 77L).put("title", "First").put("dueAt", System.currentTimeMillis() + 60_000L))
                .put(org.json.JSONObject().put("id", 77L).put("title", "Second").put("dueAt", System.currentTimeMillis() + 120_000L))
            prefs.edit().putString("tasks", duplicateTasks.toString()).commit()
            val failure = runCatching { ReminderBootReceiver.restoreOrThrow(context) }.exceptionOrNull()
            assertTrue("Duplicate task IDs must not silently share one alarm", failure != null)
        } finally {
            val editor = prefs.edit().clear()
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.commit()
            ReminderAlarmScheduler.cancel(context, 77L)
            runCatching { ReminderBootReceiver.restore(context) }
        }
    }

    @Test
    fun strictRestoreRejectsMalformedPlannerDataInsteadOfReportingSuccess() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val old = prefs.all.toMap()
        try {
            prefs.edit().clear()
                .putBoolean("daily_briefing_enabled", false)
                .putString("tasks", "{malformed")
                .commit()
            val failure = runCatching { ReminderBootReceiver.restoreOrThrow(context) }.exceptionOrNull()
            assertTrue("Strict reminder restore must surface malformed task data", failure != null)
        } finally {
            val editor = prefs.edit().clear()
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.commit()
            runCatching { ReminderBootReceiver.restore(context) }
        }
    }
}
