package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserBackupManagerInstrumentedTest {
    @Test
    fun invalidLearnedProfileIsRejectedBeforeAnyPreferenceMutation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nova = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val planner = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val oldName = nova.getString("assistant_name", null)
        val oldTasks = planner.getString("tasks", null)
        val oldBriefing = planner.getBoolean("daily_briefing_enabled", false)
        val payload = JSONObject()
            .put("schema", "shraddha-backup-v3")
            .put("knowledgeGraph", JSONObject()
                .put("nodes", JSONArray())
                .put("edges", JSONArray()))
            .put("activeProject", "")
            .put("tasks", "[]")
            .put("learnedAppProfiles", JSONArray().put(
                JSONObject().put("packageName", "not-a-package").put("displayName", "Invalid")
            ))
        val envelope = SecureBackupCodec.encrypt(payload.toString(), "correct horse battery".toCharArray())

        val result = UserBackupManager(context).restore(envelope, "correct horse battery".toCharArray())

        assertTrue("Invalid learned profile must reject the backup", result.isFailure)
        assertEquals(oldName, nova.getString("assistant_name", null))
        assertEquals(oldTasks, planner.getString("tasks", null))
        assertEquals(oldBriefing, planner.getBoolean("daily_briefing_enabled", false))
    }
}
