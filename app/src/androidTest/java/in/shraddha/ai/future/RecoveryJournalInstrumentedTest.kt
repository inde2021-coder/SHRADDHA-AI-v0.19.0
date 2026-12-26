package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.brain.SecureMemoryVault
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryJournalInstrumentedTest {
    private data class TestStorage(
        val preferenceName: String,
        val keyAlias: String,
        val legacyPreferenceName: String
    )

    private fun testStorage(): TestStorage {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        return TestStorage(
            "shraddha_test_recovery_$suffix",
            "shraddha_test_recovery_aes_$suffix",
            "shraddha_test_knowledge_graph_legacy_$suffix"
        )
    }

    private fun cleanup(context: Context, storage: TestStorage) {
        context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(storage.legacyPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(storage.keyAlias)
            }
        }
    }

    @Test fun encryptedKnowledgeGraphLoadPurgesAnyStalePlaintextLegacyMirror() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = testStorage()
        val vault = SecureMemoryVault(context, storage.preferenceName, storage.keyAlias)
        val store = PersistentKnowledgeGraph(context, vault, storage.legacyPreferenceName)
        val legacy = context.getSharedPreferences(storage.legacyPreferenceName, Context.MODE_PRIVATE)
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
            cleanup(context, storage)
        }
    }

    @Test fun interruptedProjectLabWorkflowsRestorePausedAndNeverRunning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = testStorage()
        val encrypted = EncryptedFeatureStore(context, storage.preferenceName, storage.keyAlias)
        val store = ProjectWorkflowStore(context, encrypted)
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
            cleanup(context, storage)
        }
    }

    @Test fun queuedCouncilEvidenceRestoresAsFailedWithoutReplayingWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = testStorage()
        val encrypted = EncryptedFeatureStore(context, storage.preferenceName, storage.keyAlias)
        val store = CouncilEvidenceStore(context, encrypted)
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
            cleanup(context, storage)
        }
    }
}
