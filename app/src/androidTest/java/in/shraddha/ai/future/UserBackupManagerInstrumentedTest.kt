package `in`.shraddha.ai.future

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.voice.ConversationMemory
import com.Lia.assistant.voice.MemoryRole
import `in`.shraddha.ai.brain.UnifiedMemoryRepository
import `in`.shraddha.ai.brain.PersonMemoryStore
import `in`.shraddha.ai.brain.PersonalKnowledgeStore
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.cloud.DeviceUserRecordsBackupStore
import `in`.shraddha.ai.operator.website.AkkpsLocalCommonFieldMemory
import `in`.shraddha.ai.operator.website.AkkpsBoundary
import `in`.shraddha.ai.operator.website.AkkpsBoundaryStore
import `in`.shraddha.ai.operator.website.AkkpsBoundaryDraftStore
import `in`.shraddha.ai.operator.website.AkkpsPortableBackupStore
import `in`.shraddha.ai.operator.website.AkkpsGeoPoint
import `in`.shraddha.ai.operator.learning.WorkflowCheckpoint
import `in`.shraddha.ai.operator.learning.WorkflowCheckpointStore

class UserBackupManagerInstrumentedTest {
    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()
    @Test
    fun encryptedBackupRoundTripsAndNeverRestoresActiveMicrophoneFlags() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nova = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val planner = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val oldNova = nova.all.toMap()
        val oldPlanner = planner.all.toMap()
        val memory = UnifiedMemoryRepository(context)
        val oldMemoryValue = memory.listLocalRecords().getOrThrow()
            .firstOrNull { it.key == "backup_roundtrip_test" }?.value
        val checkpointStore = WorkflowCheckpointStore(context)
        val oldCheckpoint = checkpointStore.getResult("com.example.backup", "roundtrip").getOrThrow()
        try {
            nova.edit().putString(
                NovaPreferences.Keys.USER_NAME,
                nova.getString(NovaPreferences.Keys.USER_NAME, "Friend") ?: "Friend"
            ).commit()
            planner.edit().putString("tasks", planner.getString("tasks", "[]") ?: "[]").commit()
            memory.save("backup_roundtrip_test", "saved local timeline value").getOrThrow()
            check(checkpointStore.save(WorkflowCheckpoint(
                packageName = "com.example.backup",
                workflowName = "roundtrip",
                workflowHash = "a".repeat(64),
                nextStep = 0,
                totalSteps = 1,
                state = "EXECUTING",
                expectedText = "Saved successfully",
                beforeScreenFingerprint = "b".repeat(64),
                expectedTextAbsentBefore = true
            )))
            val envelope = UserBackupManager(context).export("correct horse battery".toCharArray())
            nova.edit()
                .putBoolean(NovaPreferences.Keys.VOICE_SESSION_ENABLED, true)
                .putBoolean(NovaPreferences.Keys.WAKE_WORD_ENABLED, true)
                .putString(NovaPreferences.Keys.USER_NAME, "Temporary Test Value")
                .commit()
            planner.edit().putString("tasks", "[]").commit()
            memory.save("backup_roundtrip_test", "temporary local value").getOrThrow()
            checkpointStore.clear("com.example.backup", "roundtrip")

            val restorePassphrase = "correct horse battery".toCharArray()
            val restored = UserBackupManager(context).restore(envelope, restorePassphrase)

            assertTrue("A valid encrypted backup should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            assertTrue("Restore passphrase must be zeroed after success", restorePassphrase.all { it == '\u0000' })
            assertEquals(oldPlanner["tasks"] ?: "[]", planner.all["tasks"])
            assertEquals(false, nova.getBoolean(NovaPreferences.Keys.VOICE_SESSION_ENABLED, true))
            assertEquals(false, nova.getBoolean(NovaPreferences.Keys.WAKE_WORD_ENABLED, true))
            assertEquals(oldNova[NovaPreferences.Keys.USER_NAME] ?: "Friend", nova.all[NovaPreferences.Keys.USER_NAME])
            assertEquals(
                "saved local timeline value",
                memory.load("backup_roundtrip_test").getOrThrow().value
            )
            val restoredCheckpoint = checkpointStore.getResult("com.example.backup", "roundtrip").getOrThrow()
                ?: error("Backed-up workflow checkpoint was not restored")
            assertEquals("FAILED", restoredCheckpoint.state)
            assertEquals("", restoredCheckpoint.expectedText)
            assertEquals("", restoredCheckpoint.beforeScreenFingerprint)
            assertEquals(false, restoredCheckpoint.expectedTextAbsentBefore)
        } finally {
            if (oldMemoryValue == null) memory.delete("backup_roundtrip_test").getOrThrow()
            else memory.save("backup_roundtrip_test", oldMemoryValue).getOrThrow()
            if (oldCheckpoint == null) checkpointStore.clear("com.example.backup", "roundtrip")
            else check(checkpointStore.save(oldCheckpoint))
            restorePreferences(nova, oldNova)
            restorePreferences(planner, oldPlanner)
            runCatching { ReminderBootReceiver.restore(context) }
        }
    }

    @Test
    fun restoresLegacyAuthenticatedV2JsonEnvelope() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = JSONObject()
            .put("schema", "shraddha-backup-v2")
            .put("knowledgeGraph", JSONObject()
                .put("nodes", JSONArray())
                .put("edges", JSONArray()))
            .put("activeProject", "")
            .put("tasks", "[]")
        val envelope = EncryptedBackupCodec.encrypt(
            payload.toString(),
            "correct horse battery".toCharArray()
        )
        val passphrase = "correct horse battery".toCharArray()

        val restored = UserBackupManager(context).restore(envelope, passphrase)

        assertTrue("Legacy authenticated v2 backup should remain restorable: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
        assertTrue("Legacy restore passphrase must be zeroed", passphrase.all { it == '\u0000' })
    }

    @Test
    fun restoreAlwaysClearsPassphraseOnFailure() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val passphrase = "incorrect-or-invalid".toCharArray()
        val result = UserBackupManager(context).restore("not-an-encrypted-backup", passphrase)
        assertTrue("Malformed backup must fail", result.isFailure)
        assertTrue("Restore passphrase must be zeroed after failure", passphrase.all { it == '\u0000' })
    }

    @Test
    fun userBackupRoundTripsOnlyOptedInVoiceConversationHistory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ConversationMemory.initialize(context)
        val original = ConversationMemory.exportForBackup(context)
        try {
            ConversationMemory.restoreFromBackup(context, JSONObject()
                .put("version", 1).put("enabled", false).put("turns", JSONArray())).getOrThrow()
            ConversationMemory.setPersistenceEnabled(context, true).getOrThrow()
            ConversationMemory.recordTurn(MemoryRole.USER, "Backup voice history integration")
            ConversationMemory.recordTurn(MemoryRole.ASSISTANT, "Stored with explicit opt-in")

            val envelope = UserBackupManager(context).export("voice history integration".toCharArray())
            ConversationMemory.setPersistenceEnabled(context, false).getOrThrow()
            val restored = UserBackupManager(context).restore(
                envelope, "voice history integration".toCharArray()
            )

            assertTrue("User backup should restore opted-in voice history: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            val voiceBackup = ConversationMemory.exportForBackup(context)
            assertTrue(voiceBackup.getBoolean("enabled"))
            assertEquals(2, voiceBackup.getJSONArray("turns").length())
            assertEquals(
                "Backup voice history integration",
                voiceBackup.getJSONArray("turns").getJSONObject(0).getString("text")
            )
        } finally {
            ConversationMemory.restoreFromBackup(context, original).getOrThrow()
        }
    }

    @Test
    fun malformedTypedFieldsAreRejectedBeforeAnyPreferenceMutation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nova = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val planner = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val oldNova = nova.all.toMap()
        val oldPlanner = planner.all.toMap()
        val graph = JSONObject().put("nodes", JSONArray()).put("edges", JSONArray())
        val malformedPayloads = listOf(
            JSONObject().put("schema", 7),
            JSONObject().put("schema", "shraddha-backup-v3").put("createdAt", "not-a-timestamp")
                .put("knowledgeGraph", graph),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("createdAt", System.currentTimeMillis() + 48L * 60L * 60L * 1000L)
                .put("knowledgeGraph", graph),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", JSONObject().put("nodes", JSONArray().put(
                    JSONObject().put("id", "node-a").put("label", 123).put("updatedAt", 1L)
                )).put("edges", JSONArray())),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", JSONObject().put("nodes", JSONArray().put(
                    JSONObject().put("id", "node-a").put("label", "hidden\u202Elabel").put("updatedAt", 1L)
                )).put("edges", JSONArray())),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", graph)
                .put("tasks", JSONArray().put(
                    JSONObject().put("id", "99").put("title", "Task").put("dueAt", 1_900_000_000_000L)
                ).toString()),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", graph)
                .put("tasks", JSONArray().put(
                    JSONObject().put("id", 99L).put("title", "Task")
                        .put("dueAt", 1_900_000_000_000L).put("done", "false")
                ).toString()),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", graph)
                .put("tasks", JSONArray().put(
                    JSONObject().put("id", 100L).put("title", "hidden\u202Etitle")
                        .put("dueAt", 1_900_000_000_000L)
                ).toString()),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", graph)
                .put("tasks", JSONArray().put(
                    JSONObject().put("id", 101L).put("title", "Task")
                        .put("note", "hidden\u0001note").put("dueAt", 1_900_000_000_000L)
                ).toString()),
            JSONObject().put("schema", "shraddha-backup-v3")
                .put("knowledgeGraph", graph)
                .put("activeProject", JSONObject().put("name", "hidden\u202Eproject").toString())
        )
        malformedPayloads.forEachIndexed { index, payload ->
            if (!payload.has("activeProject")) payload.put("activeProject", "")
            payload.put("tasks", payload.optString("tasks", "[]"))
            val envelope = SecureBackupCodec.encrypt(payload.toString(), "correct horse battery".toCharArray())
            val result = UserBackupManager(context).restore(
                envelope,
                "correct horse battery".toCharArray()
            )
            assertTrue("Malformed backup $index must be rejected", result.isFailure)
            assertEquals(oldNova, nova.all)
            assertEquals(oldPlanner, planner.all)
        }
    }

    @Test
    fun encryptedBackupRoundTripsConsentGatedPeopleMemory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PersonMemoryStore(context)
        store.setOnlineAiContextConsent(true).getOrThrow()
        val original = store.snapshotForRollback().getOrThrow()
        val personId = "backup-person-0001"
        try {
            store.save(
                name = "Backup Test Person",
                relationship = "Friend",
                notes = "User-approved note",
                explicitConsent = true,
                id = personId,
                now = 1_800_000_000_000L
            ).getOrThrow()
            val envelope = UserBackupManager(context).export("people memory backup".toCharArray())
            store.clear().getOrThrow()

            val restored = UserBackupManager(context).restore(
                envelope,
                "people memory backup".toCharArray()
            )
            assertTrue("People Memory must restore from the encrypted backup: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            val person = store.findById(personId).getOrThrow()
                ?: error("People Memory record was not restored")
            assertEquals("Backup Test Person", person.name)
            assertEquals("Friend", person.relationship)
            assertEquals("User-approved note", person.notes)
            assertEquals(1_800_000_000_000L, person.consentedAt)
            assertTrue(!store.isOnlineAiContextAllowed().getOrThrow())
        } finally {
            store.restoreSnapshotForRollback(original).getOrThrow()
            assertTrue(store.isOnlineAiContextAllowed().getOrThrow())
        }
    }

    @Test
    fun encryptedBackupRoundTripsPersonalTimelineSkillsAndRoutines() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PersonalKnowledgeStore(context)
        val original = store.exportForBackup().getOrThrow()
        val eventId = "backup-event-001"
        val skillId = "backup-skill-001"
        val routineId = "backup-routine-001"
        try {
            store.addTimelineEvent(PersonalKnowledgeStore.TimelineEvent(
                eventId, "Backup event", "personal", 1_800_000_000_000L, "portable note"
            )).getOrThrow()
            store.addApprovedSkillExample(true, PersonalKnowledgeStore.SkillExample(
                skillId, "formatting", "input", "approved output", 1_800_000_000_001L
            )).getOrThrow()
            store.saveRoutine(PersonalKnowledgeStore.Routine(
                routineId, "Backup routine", "manual", "prepare a draft", true, true, 1_800_000_000_002L
            )).getOrThrow()

            val envelope = UserBackupManager(context).export("personal knowledge backup".toCharArray())
            store.clearAll().getOrThrow()
            val restored = UserBackupManager(context).restore(
                envelope, "personal knowledge backup".toCharArray()
            )

            assertTrue("Personal knowledge records should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            assertEquals("portable note", store.searchTimeline("Backup event").getOrThrow()
                .single { it.id == eventId }.note)
            assertEquals("approved output", store.skillExamples("formatting").getOrThrow()
                .single { it.id == skillId }.approvedOutput)
            assertTrue(store.routines().getOrThrow().any { it.id == routineId && it.enabled })
        } finally {
            store.restoreFromBackup(original).getOrThrow()
        }
    }

    @Test
    fun encryptedBackupRoundTripsAkkpsBoundariesAndGpsDrafts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val portable = AkkpsPortableBackupStore(context)
        val original = portable.exportForBackup().getOrThrow()
        val boundaries = AkkpsBoundaryStore(context)
        val drafts = AkkpsBoundaryDraftStore(context)
        val encrypted = EncryptedFeatureStore(context)
        val emptyInventory = "{\"version\":1,\"modules\":[]}"
        val inventoryRecords = mapOf(
            "akkps_runner_module_inventory_v1" to emptyInventory,
            "akkps_runner_observed_module_inventory_v1" to emptyInventory
        )
        val plotId = "backup-plot-001"
        val points = listOf(
            AkkpsGeoPoint(23.0000, 79.0000),
            AkkpsGeoPoint(23.0000, 79.0010),
            AkkpsGeoPoint(23.0010, 79.0010),
            AkkpsGeoPoint(23.0010, 79.0000)
        )
        try {
            boundaries.save(plotId, AkkpsBoundary(points, source = "user-drawn"))
            drafts.save(plotId, points, 4.5f)
            inventoryRecords.forEach { (key, value) -> encrypted.put(key, value).getOrThrow() }
            val envelope = UserBackupManager(context).export("akkps backup passphrase".toCharArray())
            portable.restoreFromBackup(JSONObject().put("version", 1).put("records", JSONObject())).getOrThrow()

            val restored = UserBackupManager(context).restore(
                envelope, "akkps backup passphrase".toCharArray()
            )
            assertTrue("AKKPS local records should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            assertEquals(points, boundaries.load(plotId)?.points)
            assertEquals(points, drafts.load(plotId)?.points)
            assertEquals(4.5f, drafts.load(plotId)?.bestAccuracyMeters ?: -1f, 0.001f)
            inventoryRecords.forEach { (key, value) ->
                assertEquals(value, encrypted.get(key).getOrThrow())
            }
        } finally {
            portable.restoreFromBackup(original).getOrThrow()
        }
    }

    @Test
    fun encryptedBackupRoundTripsOfflineMainBrainTaskQueueWithoutReplayingRunningWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = MainBrainSchedulerStore(context)
        val original = store.snapshotForRollback().getOrThrow()
        try {
            val scheduler = SharedTaskScheduler()
            scheduler.submitAll(listOf(
                SharedTaskScheduler.Task(
                    id = "backup_task_001",
                    title = "Portable offline task",
                    priority = 2,
                    payload = "user-authored task details"
                )
            ))
            store.save(scheduler.snapshot())
            val envelope = UserBackupManager(context).export("offline queue backup".toCharArray())
            store.restoreFromBackup(JSONArray()).getOrThrow()

            val restored = UserBackupManager(context).restore(
                envelope, "offline queue backup".toCharArray()
            )
            assertTrue("Offline task queue should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            val task = store.load().single { it.task.id == "backup_task_001" }
            assertEquals(SharedTaskScheduler.State.CANCELLED, task.state)
            assertTrue(task.error.orEmpty().contains("was not resumed or replayed"))
            assertEquals("user-authored task details", task.task.payload)

            val localPending = SharedTaskScheduler()
            localPending.submitAll(listOf(
                SharedTaskScheduler.Task(id = "rollback_pending_001", title = "Local rollback task")
            ))
            store.save(localPending.snapshot())
            val localSnapshot = store.snapshotForRollback().getOrThrow()
            store.restoreFromBackup(JSONArray()).getOrThrow()
            store.restoreSnapshotForRollback(localSnapshot).getOrThrow()
            assertEquals(
                SharedTaskScheduler.State.PENDING,
                store.load().single { it.task.id == "rollback_pending_001" }.state
            )

            val running = SharedTaskScheduler()
            running.submitAll(listOf(
                SharedTaskScheduler.Task(id = "interrupted_task_001", title = "Interrupted task")
            ))
            running.claimReady()
            store.save(running.snapshot())
            val interrupted = store.exportForBackup().getOrThrow()
            store.restoreFromBackup(interrupted).getOrThrow()
            assertEquals(
                SharedTaskScheduler.State.CANCELLED,
                store.load().single { it.task.id == "interrupted_task_001" }.state
            )

            val failedCouncil = SharedTaskScheduler()
            failedCouncil.submitAll(listOf(
                SharedTaskScheduler.Task(
                    id = "failed_council_001",
                    title = "Background council",
                    payload = """{"kind":"background_council","goal":"review"}"""
                )
            ))
            failedCouncil.failPending("failed_council_001", "Previous provider request failed.")
            store.save(failedCouncil.snapshot())
            val failedEnvelope = UserBackupManager(context).export("failed council backup".toCharArray())
            store.restoreFromBackup(JSONArray()).getOrThrow()
            val failedRestored = UserBackupManager(context).restore(
                failedEnvelope, "failed council backup".toCharArray()
            )
            assertTrue("Failed council task backup should restore", failedRestored.isSuccess)
            assertEquals(
                SharedTaskScheduler.State.CANCELLED,
                store.load().single { it.task.id == "failed_council_001" }.state
            )
        } finally {
            store.restoreSnapshotForRollback(original).getOrThrow()
            MainBrainSchedulerRuntime.reloadFromStore(context, resumeSafeCouncil = true)
        }
    }

    @Test
    fun encryptedBackupRoundTripsPeopleCareAndTaskRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val encrypted = EncryptedFeatureStore(context)
        val portable = DeviceUserRecordsBackupStore(context)
        val original = portable.exportForBackup().getOrThrow()
        val expected = mapOf(
            "person_directory" to """[{"id":"backup-person-001"}]""",
            "kids_profile" to "{}",
            "kids_care_log" to "[]",
            "task_inbox" to "[]"
        )
        try {
            expected.forEach { (key, value) -> encrypted.put(key, value).getOrThrow() }
            val envelope = UserBackupManager(context).export("device user records backup".toCharArray())
            portable.restoreFromBackup(JSONObject().put("version", 1).put("records", JSONObject())).getOrThrow()

            val restored = UserBackupManager(context).restore(
                envelope, "device user records backup".toCharArray()
            )
            assertTrue("People, care and task records should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            expected.forEach { (key, value) ->
                assertEquals(value, encrypted.get(key).getOrThrow())
            }
        } finally {
            portable.restoreFromBackup(original).getOrThrow()
        }
    }

    @Test
    fun encryptedBackupRoundTripsOnlyApprovedAkkpsCommonDefaults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expected = listOf(
            "district" to "Jabalpur",
            "block" to "Panagar",
            "tehsil" to "Panagar"
        )
        val original = AkkpsLocalCommonFieldMemory.snapshot(context)
        try {
            AkkpsLocalCommonFieldMemory.rememberVerified(
                context, expected.map { it.first to it.second }
            ).getOrThrow()
            val envelope = UserBackupManager(context).export("akkps defaults backup".toCharArray())
            AkkpsLocalCommonFieldMemory.restoreSnapshot(context, JSONObject()).getOrThrow()

            val restored = UserBackupManager(context).restore(
                envelope, "akkps defaults backup".toCharArray()
            )
            assertTrue("AKKPS common defaults should restore: ${restored.exceptionOrNull()?.stackTraceToString()}", restored.isSuccess)
            val values = AkkpsLocalCommonFieldMemory.snapshot(context)
            expected.forEach { (key, value) -> assertEquals(value, values.getString(key)) }
        } finally {
            AkkpsLocalCommonFieldMemory.restoreSnapshot(context, original).getOrThrow()
        }
    }

    @Test
    fun corruptAkkpsCommonDefaultsArePreservedWhenSavingVerifiedValues() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("akkps_local_common_fields", Context.MODE_PRIVATE)
        val original = prefs.getString("verified_defaults", null)
        val corrupt = "{not-json"
        try {
            prefs.edit().putString("verified_defaults", corrupt).commit()
            val result = AkkpsLocalCommonFieldMemory.rememberVerified(
                context, listOf("district" to "Jabalpur")
            )
            assertTrue(result.isFailure)
            assertEquals(corrupt, prefs.getString("verified_defaults", null))
        } finally {
            val editor = prefs.edit()
            if (original == null) editor.remove("verified_defaults") else editor.putString("verified_defaults", original)
            editor.commit()
        }
    }

    private fun restorePreferences(preferences: android.content.SharedPreferences, values: Map<String, *>) {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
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
    }

    @Test
    fun optedInVoiceHistoryCanBeRestoredAndReencryptedOnDestinationKeystore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = ConversationMemory.exportForBackup(context)
        val sample = JSONObject()
            .put("version", 1)
            .put("enabled", true)
            .put("turns", JSONArray().put(
                JSONObject().put("role", "USER").put("text", "A harmless backup round-trip phrase")
            ))
        try {
            ConversationMemory.restoreFromBackup(context, sample).getOrThrow()
            val exported = ConversationMemory.exportForBackup(context)
            assertTrue(exported.getBoolean("enabled"))
            assertEquals(
                "A harmless backup round-trip phrase",
                exported.getJSONArray("turns").getJSONObject(0).getString("text")
            )
        } finally {
            ConversationMemory.restoreFromBackup(context, original).getOrThrow()
        }
    }

    @Test
    fun voiceConversationBackupRequiresExplicitOptInAndRejectsSensitiveTurns() {
        val disabledWithHistory = JSONObject()
            .put("version", 1)
            .put("enabled", false)
            .put("turns", JSONArray().put(
                JSONObject().put("role", "USER").put("text", "Remember this harmless note")
            ))
        assertTrue(ConversationMemory.validateBackup(disabledWithHistory).isFailure)

        val optedIn = JSONObject()
            .put("version", 1)
            .put("enabled", true)
            .put("turns", JSONArray().put(
                JSONObject().put("role", "USER").put("text", "Please remember my password is abc123")
            ))
        assertTrue(ConversationMemory.validateBackup(optedIn).isFailure)

        val validDisabled = JSONObject()
            .put("version", 1)
            .put("enabled", false)
            .put("turns", JSONArray())
        assertTrue(ConversationMemory.validateBackup(validDisabled).isSuccess)

        val unexpectedEnvelopeField = JSONObject(validDisabled.toString()).put("deviceKey", "must-not-transfer")
        assertTrue(ConversationMemory.validateBackup(unexpectedEnvelopeField).isFailure)

        val controlCharacter = JSONObject()
            .put("version", 1)
            .put("enabled", true)
            .put("turns", JSONArray().put(
                JSONObject().put("role", "USER").put("text", "hidden\u0000control")
            ))
        assertTrue(ConversationMemory.validateBackup(controlCharacter).isFailure)
    }

    @Test
    fun invalidPersonalMemorySectionIsRejectedBeforeAnyPreferenceMutation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nova = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val planner = context.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val oldName = nova.getString(NovaPreferences.Keys.ASSISTANT_NAME, null)
        val oldTasks = planner.getString("tasks", null)
        val payload = JSONObject()
            .put("schema", "shraddha-backup-v3")
            .put("knowledgeGraph", JSONObject()
                .put("nodes", JSONArray())
                .put("edges", JSONArray()))
            .put("activeProject", "")
            .put("tasks", "[]")
            .put("personalMemoryRecords", JSONArray().put(
                JSONObject().put("key", "../unsafe").put("value", "must not be restored")
            ))
        val envelope = SecureBackupCodec.encrypt(payload.toString(), "correct horse battery".toCharArray())

        val result = UserBackupManager(context).restore(envelope, "correct horse battery".toCharArray())

        assertTrue("Invalid personal-memory keys must reject the backup", result.isFailure)
        assertEquals(oldName, nova.getString(NovaPreferences.Keys.ASSISTANT_NAME, null))
        assertEquals(oldTasks, planner.getString("tasks", null))
    }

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
