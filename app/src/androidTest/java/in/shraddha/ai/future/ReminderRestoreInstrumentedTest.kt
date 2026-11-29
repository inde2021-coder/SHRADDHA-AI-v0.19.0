package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Test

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
