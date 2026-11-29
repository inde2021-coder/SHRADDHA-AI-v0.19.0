package `in`.shraddha.ai.cloud

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.brain.SecureMemoryVault
import `in`.shraddha.ai.future.ExpertProjectLibrary
import `in`.shraddha.ai.future.KnowledgeGraph
import `in`.shraddha.ai.future.PersistentKnowledgeGraph
import `in`.shraddha.ai.operator.learning.AppProfileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class DeviceRecoveryBundleInstrumentedTest {
    @Test fun selectedDataSnapshotRestoresPersonWorkflowsPreferencesAndMemory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedFeatureStore(context)
        val memory = SecureMemoryVault(context)
        val projectPrefs = context.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = context.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val mirrorPrefs = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val graphPrefs = context.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val projectLibrary = ExpertProjectLibrary(context)
        val graphStore = PersistentKnowledgeGraph(context)
        // Run legacy migrations before snapshotting so cleanup preserves the migrated records.
        AppProfileStore(context).all()
        projectLibrary.load().getOrThrow()
        val oldGraphModel = graphStore.load().getOrThrow()
        val prefixes = setOf("person_directory", "kids_profile", "kids_care_log", "task_inbox", "workflow_checkpoint_", "app_profile_", "expert_project_library")
        val oldRecords = store.getAllWithPrefixes(prefixes).getOrThrow()
        val oldMemory = memory.load().getOrThrow()
        val oldProject = projectPrefs.all.toMap()
        val oldTwin = twinPrefs.all.toMap()
        val oldMirror = mirrorPrefs.all.toMap()
        val oldGraph = graphPrefs.all.toMap()
        try {
            store.replaceAllWithPrefixes(emptyMap(), prefixes).getOrThrow()
            store.put("person_directory", "[]").getOrThrow()
            store.put("workflow_checkpoint_0123456789abcdef0123456789abcdef", JSONObject()
                .put("packageName", "com.example.app")
                .put("workflowName", "test")
                .put("workflowHash", "a".repeat(64))
                .put("nextStep", 0)
                .put("totalSteps", 1)
                .put("state", "EXECUTING")
                .put("updatedAt", System.currentTimeMillis()).toString()).getOrThrow()
            memory.save("private recovery note").getOrThrow()
            check(graphStore.clear())
            projectPrefs.edit().putString("active_project", "{\"title\":\"Test project\"}").commit()
            twinPrefs.edit().putString("name", "Shraddha").putString("language", "Hindi").putString("style", "step-by-step").commit()
            graphPrefs.edit().putString("nodes", "[{\"id\":\"node-1\",\"label\":\"Test node\",\"kind\":\"Note\",\"note\":\"\",\"updated\":1700000000000}]").commit()
            projectLibrary.save("Test expert project", "Encrypted output", "electronics", "course", "gemini").getOrThrow()

            val bundle = DeviceRecoveryBundle.capture(context).getOrThrow()
            val preview = DeviceRecoveryBundle.preview(bundle).getOrThrow()
            assertEquals(3, preview.recordCount)
            assertEquals(0, preview.appProfileCount)
            assertEquals(1, preview.expertProjectCount)
            assertEquals(1, preview.workflowCheckpointCount)
            assertTrue(preview.hasMemory)
            assertTrue(preview.hasActiveProject)
            assertTrue(preview.hasKnowledgeGraph)

            store.put("person_directory", "[{\"id\":\"person_0001\"}]").getOrThrow()
            store.put("task_inbox", "[{\"id\":\"new\"}]").getOrThrow()
            memory.save("changed local note").getOrThrow()
            projectPrefs.edit().putString("active_project", "changed").commit()
            twinPrefs.edit().putString("name", "Changed").commit()
            graphStore.save(KnowledgeGraph()).getOrThrow()
            projectLibrary.save("Changed expert project", "Changed output", "creator", "create", "openai").getOrThrow()

            DeviceRecoveryBundle.restore(context, bundle).getOrThrow()
            assertEquals("[]", store.get("person_directory").getOrThrow())
            assertEquals("", store.get("task_inbox").getOrThrow())
            assertEquals("private recovery note", memory.load().getOrThrow())
            assertEquals("{\"title\":\"Test project\"}", projectPrefs.getString("active_project", ""))
            assertEquals("Shraddha", twinPrefs.getString("name", ""))
            val restoredGraph = graphStore.load().getOrThrow()
            assertEquals("node-1", restoredGraph.allNodes().single().id)
            assertEquals("Test node", restoredGraph.allNodes().single().label)
            assertEquals("Test expert project", projectLibrary.load().getOrThrow().single().title)
            val recoveredCheckpoint = JSONObject(
                store.get("workflow_checkpoint_0123456789abcdef0123456789abcdef").getOrThrow()
            )
            assertEquals("FAILED", recoveredCheckpoint.optString("state"))
            assertEquals("private recovery note", mirrorPrefs.getString("notes", ""))
        } finally {
            store.replaceAllWithPrefixes(oldRecords, prefixes).getOrThrow()
            if (oldMemory.isBlank()) memory.clear() else memory.save(oldMemory).getOrThrow()
            restorePrefs(projectPrefs, oldProject)
            restorePrefs(twinPrefs, oldTwin)
            restorePrefs(mirrorPrefs, oldMirror)
            graphStore.save(oldGraphModel).getOrThrow()
            restorePrefs(graphPrefs, oldGraph)
        }
    }

    private fun restorePrefs(prefs: android.content.SharedPreferences, snapshot: Map<String, *>) {
        val editor = prefs.edit().clear()
        snapshot.forEach { (key, value) ->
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

    @Test fun v3RecoveryRoundTripsEncryptedKnowledgeGraphRelationships() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val graphStore = PersistentKnowledgeGraph(context)
        val legacyPrefs = context.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val memory = SecureMemoryVault(context)
        val featureStore = EncryptedFeatureStore(context)
        val prefixes = setOf("person_directory", "kids_profile", "kids_care_log", "task_inbox", "workflow_checkpoint_", "app_profile_", "expert_project_library")
        val projectPrefs = context.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = context.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val mirrorPrefs = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val oldGraph = graphStore.load().getOrThrow()
        val oldLegacy = legacyPrefs.all.toMap()
        val oldRecords = featureStore.getAllWithPrefixes(prefixes).getOrThrow()
        val oldMemory = memory.load().getOrThrow()
        val oldProject = projectPrefs.all.toMap()
        val oldTwin = twinPrefs.all.toMap()
        val oldMirror = mirrorPrefs.all.toMap()
        try {
            val graph = KnowledgeGraph()
            graph.upsert(`in`.shraddha.ai.future.KnowledgeNode("recovery-a", "Recovery A", "project", "First note"))
            graph.upsert(`in`.shraddha.ai.future.KnowledgeNode("recovery-b", "Recovery B", "project", "Second note"))
            graph.connect("recovery-a", "related_to", "recovery-b")
            graphStore.save(graph).getOrThrow()
            legacyPrefs.edit().remove("nodes").commit()

            val bundle = DeviceRecoveryBundle.capture(context).getOrThrow()
            val preview = DeviceRecoveryBundle.preview(bundle).getOrThrow()
            assertTrue(preview.hasKnowledgeGraph)

            graphStore.save(KnowledgeGraph()).getOrThrow()
            DeviceRecoveryBundle.restore(context, bundle).getOrThrow()
            val restored = graphStore.load().getOrThrow()
            assertEquals(2, restored.allNodes().size)
            assertEquals(1, restored.allEdges().size)
            assertEquals("related_to", restored.allEdges().single().relation)
        } finally {
            featureStore.replaceAllWithPrefixes(oldRecords, prefixes).getOrThrow()
            if (oldMemory.isBlank()) memory.clear() else memory.save(oldMemory).getOrThrow()
            restorePrefs(projectPrefs, oldProject)
            restorePrefs(twinPrefs, oldTwin)
            restorePrefs(mirrorPrefs, oldMirror)
            graphStore.save(oldGraph).getOrThrow()
            restorePrefs(legacyPrefs, oldLegacy)
        }
    }

    @Test fun legacyV2RecoveryBundleStillRestoresItsKnowledgeGraph() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val graphStore = PersistentKnowledgeGraph(context)
        val legacyPrefs = context.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val memory = SecureMemoryVault(context)
        val featureStore = EncryptedFeatureStore(context)
        val prefixes = setOf("person_directory", "kids_profile", "kids_care_log", "task_inbox", "workflow_checkpoint_", "app_profile_", "expert_project_library")
        val projectPrefs = context.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = context.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val mirrorPrefs = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val oldGraph = graphStore.load().getOrThrow()
        val oldLegacy = legacyPrefs.all.toMap()
        val oldRecords = featureStore.getAllWithPrefixes(prefixes).getOrThrow()
        val oldMemory = memory.load().getOrThrow()
        val oldProject = projectPrefs.all.toMap()
        val oldTwin = twinPrefs.all.toMap()
        val oldMirror = mirrorPrefs.all.toMap()
        try {
            val legacyGraph = JSONObject()
                .put("id", "legacy-node")
                .put("label", "Legacy knowledge")
                .put("kind", "Note")
                .put("note", "Migrated from v2")
                .put("updated", 1_700_000_000_000L)
            val bundle = JSONObject()
                .put("version", 2)
                .put("schema", "shraddha-device-recovery-v2")
                .put("items", JSONObject())
                .put("memory", "")
                .put("preferences", JSONObject()
                    .put("activeProject", "")
                    .put("digitalTwin", JSONObject())
                    .put("knowledgeGraph", org.json.JSONArray().put(legacyGraph).toString()))
                .toString()
            val preview = DeviceRecoveryBundle.preview(bundle).getOrThrow()
            assertEquals(2, preview.version)
            assertTrue(preview.hasKnowledgeGraph)

            graphStore.save(KnowledgeGraph()).getOrThrow()
            DeviceRecoveryBundle.restore(context, bundle).getOrThrow()
            val restored = graphStore.load().getOrThrow().allNodes().single()
            assertEquals("legacy-node", restored.id)
            assertEquals("Legacy knowledge", restored.label)
        } finally {
            featureStore.replaceAllWithPrefixes(oldRecords, prefixes).getOrThrow()
            if (oldMemory.isBlank()) memory.clear() else memory.save(oldMemory).getOrThrow()
            restorePrefs(projectPrefs, oldProject)
            restorePrefs(twinPrefs, oldTwin)
            restorePrefs(mirrorPrefs, oldMirror)
            graphStore.save(oldGraph).getOrThrow()
            restorePrefs(legacyPrefs, oldLegacy)
        }
    }

    @Test fun recoveryRejectsCoercedVersionAndMalformedLegacyGraphTypes() {
        val coercedVersion = JSONObject()
            .put("version", "3")
            .put("schema", "shraddha-device-recovery-v3")
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "KG1"))
        assertTrue(DeviceRecoveryBundle.preview(coercedVersion.toString()).isFailure)

        val malformedLegacyGraph = JSONObject()
            .put("version", 2)
            .put("schema", "shraddha-device-recovery-v2")
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", org.json.JSONArray().put(
                    JSONObject().put("id", "legacy-id").put("label", 123)
                ).toString()))
        assertTrue(DeviceRecoveryBundle.preview(malformedLegacyGraph.toString()).isFailure)
    }

    @Test fun recoveryRejectsNonTextMemoryAndPreferenceFields() {
        val nonTextMemory = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("items", JSONObject())
            .put("memory", 12345)
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "KG1"))
            .toString()
        assertTrue(DeviceRecoveryBundle.preview(nonTextMemory).isFailure)

        val nonTextProject = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", 42)
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "KG1"))
            .toString()
        assertTrue(DeviceRecoveryBundle.preview(nonTextProject).isFailure)
    }

    @Test fun legacyRecoveryRejectsDuplicateKnowledgeNodeIds() {
        val duplicateNodes = org.json.JSONArray()
            .put(JSONObject().put("id", "same").put("label", "First").put("kind", "Note"))
            .put(JSONObject().put("id", "same").put("label", "Second").put("kind", "Note"))
        val bundle = JSONObject()
            .put("version", 2)
            .put("schema", "shraddha-device-recovery-v2")
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", duplicateNodes.toString()))
            .toString()
        assertTrue("Duplicate legacy knowledge nodes must be rejected", DeviceRecoveryBundle.preview(bundle).isFailure)
    }

    @Test fun recoveryV3RejectsMalformedKnowledgeGraphCodecPayload() {
        val bundle = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "KG1\\nE|YQ|cmVsYXRpb24|Yg"))
            .toString()
        assertTrue("V3 graph payload with dangling relationships must be rejected", DeviceRecoveryBundle.preview(bundle).isFailure)
    }

    @Test fun recoveryPreviewEnforcesUtf8ByteLimitForMultibyteContent() {
        val oversizedUtf8 = JSONObject()
            .put("version", 2)
            .put("schema", "shraddha-device-recovery-v2")
            .put("items", JSONObject())
            .put("memory", "😀".repeat(360_000))
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "[]"))
            .toString()
        assertTrue("UTF-8 payload above the portable size cap must be rejected", oversizedUtf8.length < 1_400_000)
        assertTrue(DeviceRecoveryBundle.preview(oversizedUtf8).isFailure)
    }

    @Test fun recoveryRejectsUnapprovedKeysAndMalformedPersonDirectory() {
        val unknown = JSONObject()
            .put("version", 2)
            .put("schema", "shraddha-device-recovery-v2")
            .put("items", JSONObject().put("api_key", "secret"))
            .put("memory", "")
            .put("preferences", JSONObject().put("activeProject", "").put("digitalTwin", JSONObject()))
            .toString()
        assertTrue(DeviceRecoveryBundle.preview(unknown).isFailure)

        val invalidPerson = JSONObject()
            .put("version", 2)
            .put("schema", "shraddha-device-recovery-v2")
            .put("items", JSONObject().put("person_directory", "[{\"id\":\"bad\"}]"))
            .put("memory", "")
            .put("preferences", JSONObject().put("activeProject", "").put("digitalTwin", JSONObject()))
            .toString()
        assertTrue(DeviceRecoveryBundle.preview(invalidPerson).isFailure)
    }

    @Test fun recoveryRejectsCreationTimestampBeyondAllowedClockSkew() {
        val futureBundle = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("createdAt", System.currentTimeMillis() + 48L * 60L * 60L * 1000L)
            .put("items", JSONObject())
            .put("memory", "")
            .put("preferences", JSONObject()
                .put("activeProject", "")
                .put("digitalTwin", JSONObject())
                .put("knowledgeGraph", "KG1"))
            .toString()

        assertTrue(
            "A recovery bundle dated more than 24 hours in the future must be rejected",
            DeviceRecoveryBundle.preview(futureBundle).isFailure
        )
    }

    @Test fun restoreRejectsUnapprovedRecordsBeforeChangingLocalState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = EncryptedFeatureStore(context)
        val memory = SecureMemoryVault(context)
        val prefixes = setOf(
            "person_directory", "kids_profile", "kids_care_log", "task_inbox",
            "workflow_checkpoint_", "app_profile_", "expert_project_library"
        )
        val projectPrefs = context.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = context.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val graphPrefs = context.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val mirrorPrefs = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val oldRecords = store.getAllWithPrefixes(prefixes).getOrThrow()
        val oldMemory = memory.load().getOrThrow()
        val oldProject = projectPrefs.all.toMap()
        val oldTwin = twinPrefs.all.toMap()
        val oldGraphPrefs = graphPrefs.all.toMap()
        val oldMirror = mirrorPrefs.all.toMap()
        val invalidBundle = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("items", JSONObject().put("api_key", "must-never-be-restored"))
            .put("memory", "untrusted memory")
            .put("preferences", JSONObject()
                .put("activeProject", "untrusted project")
                .put("digitalTwin", JSONObject().put("name", "untrusted"))
                .put("knowledgeGraph", "KG1"))
            .toString()

        val result = DeviceRecoveryBundle.restore(context, invalidBundle)

        assertTrue("Unapproved records must make restore fail", result.isFailure)
        assertEquals(oldRecords, store.getAllWithPrefixes(prefixes).getOrThrow())
        assertEquals(oldMemory, memory.load().getOrThrow())
        assertEquals(oldProject, projectPrefs.all)
        assertEquals(oldTwin, twinPrefs.all)
        assertEquals(oldGraphPrefs, graphPrefs.all)
        assertEquals(oldMirror, mirrorPrefs.all)
    }
}
