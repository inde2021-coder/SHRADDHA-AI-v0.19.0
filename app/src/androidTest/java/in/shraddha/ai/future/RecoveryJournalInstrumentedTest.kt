package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RecoveryJournalInstrumentedTest {
    @Test fun encryptedKnowledgeGraphLoadPurgesAnyStalePlaintextLegacyMirror() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PersistentKnowledgeGraph(context)
        val legacy = context.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val oldGraph = store.load().getOrThrow()
        val oldLegacy = legacy.all.toMap()
        try {
            val current = KnowledgeGraph().apply {
                upsert(KnowledgeNode("encrypted-current", "Encrypted current", "note"))
            }
            store.save(current).getOrThrow()
            legacy.edit().putString(
                "nodes",
                """[{"id":"stale-plaintext","label":"Stale plaintext","kind":"Note"}]"""
            ).commit()

            val loaded = store.load().getOrThrow()
            assertEquals("encrypted-current", loaded.allNodes().single().id)
            assertTrue("Stale plaintext graph mirror must be removed", !legacy.contains("nodes"))
        } finally {
            store.save(oldGraph).getOrThrow()
            val editor = legacy.edit().clear()
            oldLegacy.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit())
        }
    }

    @Test fun interruptedProjectLabWorkflowsRestorePausedAndNeverRunning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = ProjectWorkflowStore(context)
        val old = store.exportForBackup().getOrThrow()
        val projectId = "p-recovery_" + UUID.randomUUID().toString().replace("-", "")
        try {
            val interrupted = ProjectWorkflowSnapshot(
                projectId = projectId,
                state = ProjectWorkflowState.RUNNING,
                currentMilestoneId = "step_1",
                completedMilestoneIds = emptyList(),
                updatedAt = System.currentTimeMillis(),
                message = "Interrupted before backup",
                revision = 1L
            )
            assertTrue(store.restoreFromBackup(old + interrupted).isSuccess)
            val recovered = store.load(projectId).getOrThrow()
                ?: error("Restored Project Lab workflow is missing")
            assertEquals(ProjectWorkflowState.PAUSED, recovered.state)
            assertTrue(recovered.message.contains("Recovered after interruption") ||
                recovered.message.contains("Restored from backup"))
        } finally {
            store.restoreFromBackup(old).getOrThrow()
        }
    }

    @Test fun queuedCouncilEvidenceRestoresAsFailedWithoutReplayingWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CouncilEvidenceStore(context)
        val old = store.exportForBackup().getOrThrow()
        val taskId = "recovery_" + UUID.randomUUID().toString().replace("-", "")
        try {
            assertTrue(store.saveStatus(
                taskId = taskId,
                status = "RUNNING",
                message = "Original task was in flight"
            ).isSuccess)
            val snapshot = store.exportForBackup().getOrThrow()
            assertTrue(store.restoreFromBackup(snapshot).isSuccess)
            val recoveredStatus = store.readTask(taskId).getOrThrow()
                .single { it.has("status") && !it.has("output") }
            assertEquals("FAILED", recoveredStatus.getString("status"))
            assertTrue(recoveredStatus.getString("message").contains("not resumed or replayed"))
        } finally {
            store.restoreFromBackup(old).getOrThrow()
        }
    }
}
