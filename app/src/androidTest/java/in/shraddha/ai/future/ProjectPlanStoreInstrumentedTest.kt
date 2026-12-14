package `in`.shraddha.ai.future

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import java.security.KeyStore
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectPlanStoreInstrumentedTest {
    private data class IsolatedProjectStore(
        val store: ProjectPlanStore,
        val preferences: SharedPreferences,
        val keyAlias: String
    )

    private fun isolatedProjectStore(context: Context): IsolatedProjectStore {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_project_plans_$suffix"
        val keyAlias = "shraddha_test_project_plans_aes_$suffix"
        val encrypted = EncryptedFeatureStore(context, preferenceName, keyAlias)
        return IsolatedProjectStore(
            ProjectPlanStore(context, encrypted),
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE),
            keyAlias
        )
    }

    private fun cleanup(isolated: IsolatedProjectStore) {
        isolated.preferences.edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test fun fullUserBackupAllowsAnEmptyProjectLibrary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedProjectStore(context)
        val backup = JSONObject()
            .put("format", "shraddha-project-backup")
            .put("version", 1)
            .put("plans", JSONArray())
            .put("workflows", JSONArray())
        try {
            assertTrue(isolated.store.validateJsonBackup(backup.toString()).isSuccess)
            assertTrue(isolated.store.restoreJsonFromBackup(backup.toString()).isSuccess)
            assertTrue(isolated.store.loadAll().getOrThrow().isEmpty())
        } finally {
            cleanup(isolated)
        }
    }

    @Test fun projectPlansAndMilestonesPersistEncryptedAndCanBeDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedProjectStore(context)
        val store = isolated.store
        val title = "Private Project Lab test " + UUID.randomUUID()
        val plan = ProjectWorkspace.create(title, listOf("Research", "Build", "Review"))
        try {
            val saved = store.save(plan).getOrThrow()
            assertTrue(saved.any { it.id == plan.id })
            assertEquals(0, ProjectWorkspace.progress(saved.first { it.id == plan.id }))

            val updated = ProjectWorkspace.update(
                plan,
                milestoneId = "m1",
                state = MilestoneState.DONE,
                note = "User marked this milestone complete."
            )
            store.save(updated).getOrThrow()
            val loaded = store.loadAll().getOrThrow().first { it.id == plan.id }
            assertEquals(33, ProjectWorkspace.progress(loaded))
            assertEquals(MilestoneState.DONE, loaded.milestones.first().state)

            val encryptedValues = isolated.preferences.all
                .filterKeys { it.startsWith("project_plan_") || it.startsWith("project_workflow_") }
                .values.mapNotNull { it as? String }
            assertTrue(encryptedValues.isNotEmpty())
            assertFalse(encryptedValues.any { it.contains(title) })
            assertTrue(encryptedValues.all { it.contains(".") })

            assertTrue(store.delete(plan.id).getOrThrow().none { it.id == plan.id })
        } finally {
            store.delete(plan.id)
            cleanup(isolated)
        }
    }

    @Test fun projectBackupImportIsAtomicAndRejectsDuplicateRestore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedProjectStore(context)
        val store = isolated.store
        val plan = ProjectWorkspace.create("Backup test " + UUID.randomUUID(), listOf("Design", "Build"))
        try {
            store.save(plan).getOrThrow()
            val backup = store.exportJson().getOrThrow()
            assertTrue(backup.contains("shraddha-project-backup"))
            store.delete(plan.id).getOrThrow()
            store.importJson(backup).getOrThrow()
            val restored = store.loadAll().getOrThrow().first { it.id == plan.id }
            assertEquals(plan.title, restored.title)
            assertTrue(store.importJson(backup).isFailure)
            assertEquals(plan.title, store.loadAll().getOrThrow().first { it.id == plan.id }.title)
        } finally {
            store.delete(plan.id)
            cleanup(isolated)
        }
    }

    @Test fun projectBackupRejectsWrongFormatWithoutChangingVault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedProjectStore(context)
        val store = isolated.store
        val plan = ProjectWorkspace.create("Backup safety test " + UUID.randomUUID(), listOf("Keep"))
        try {
            store.save(plan).getOrThrow()
            assertTrue(store.importJson("{\"format\":\"unknown\",\"version\":1,\"plans\":[]}").isFailure)
            assertEquals(plan.title, store.loadAll().getOrThrow().first { it.id == plan.id }.title)
        } finally {
            store.delete(plan.id)
            cleanup(isolated)
        }
    }
}
