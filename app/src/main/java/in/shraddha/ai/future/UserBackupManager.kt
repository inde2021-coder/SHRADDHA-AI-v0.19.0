package `in`.shraddha.ai.future

import java.math.BigDecimal

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import `in`.shraddha.ai.brain.PersistentChatMemory
import `in`.shraddha.ai.brain.PersonMemoryStore
import `in`.shraddha.ai.brain.PersonalKnowledgeStore
import `in`.shraddha.ai.brain.LocalKnowledgeDocumentStore
import `in`.shraddha.ai.brain.UnifiedMemoryRepository
import `in`.shraddha.ai.cloud.DeviceUserRecordsBackupStore
import `in`.shraddha.ai.learning.CurriculumProgressStore
import `in`.shraddha.ai.operator.learning.AppProfileStore
import `in`.shraddha.ai.operator.learning.AppTrainingProfile
import `in`.shraddha.ai.operator.learning.WorkflowCheckpointStore
import `in`.shraddha.ai.operator.website.AkkpsPortableBackupStore
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.Personality
import com.Lia.assistant.data.PersonalityRepository
import com.Lia.assistant.data.assistantDataStore
import com.Lia.assistant.voice.VoiceSessionManager
import com.Lia.assistant.voice.ConversationMemory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** Explicit, passphrase-protected backup of user-managed app data. Secrets and biometrics are excluded. */
class UserBackupManager(context: Context) {
    private val app = context.applicationContext

    private fun isSafeBackupText(value: String, maxLength: Int): Boolean =
        value.length <= maxLength && value.none { character ->
            val type = Character.getType(character.code)
            (type == Character.CONTROL.toInt() &&
                character !in charArrayOf('\n', '\r', '\t')) ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }

    private fun safeBackupText(value: String, maxLength: Int): String =
        value.filterNot { character ->
            val type = Character.getType(character.code)
            (type == Character.CONTROL.toInt() &&
                character !in charArrayOf('\n', '\r', '\t')) ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }.trim().take(maxLength)

    fun export(passphrase: CharArray): String = try {
        val graph = PersistentKnowledgeGraph(app).load().getOrThrow()
        require(graph.allNodes().all { node ->
            isSafeBackupText(node.id, 120) && node.id.isNotBlank() &&
                isSafeBackupText(node.label, 160) && node.label.isNotBlank() &&
                isSafeBackupText(node.kind, 40) && node.kind.isNotBlank() &&
                isSafeBackupText(node.note, 1_000)
        } && graph.allEdges().all { edge ->
            isSafeBackupText(edge.fromId, 120) && isSafeBackupText(edge.toId, 120) &&
                isSafeBackupText(edge.relation, 60) && edge.relation.isNotBlank()
        }) { "Knowledge graph contains hidden controls or oversized labels and notes." }
        val graphJson = JSONObject()
            .put("nodes", JSONArray().apply {
                graph.allNodes().forEach { node ->
                    put(JSONObject().put("id", node.id).put("label", node.label).put("kind", node.kind)
                        .put("note", node.note).put("updatedAt", node.updatedAt))
                }
            })
            .put("edges", JSONArray().apply {
                graph.allEdges().forEach { edge ->
                    put(JSONObject().put("fromId", edge.fromId).put("relation", edge.relation).put("toId", edge.toId))
                }
            })
        val planner = app.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val tasks = planner.getString("tasks", "[]") ?: "[]"
        require(tasks.length <= 100_000) { "Task planner data is too large" }
        val twin = app.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val memoryEnabled = PersistentChatMemory.isEnabled(app)
        val voiceConversationMemoryBackup = ConversationMemory.exportForBackup(app)
        val prefs = app.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val assistantSettings = runBlocking(Dispatchers.IO) { app.assistantDataStore.data.first() }
        val settings = JSONObject()
            .put("userName", safeBackupText(prefs.getString(NovaPreferences.Keys.USER_NAME, "Friend").orEmpty(), 60))
            .put("themeMode", prefs.getString(NovaPreferences.Keys.THEME_MODE, "DARK"))
            .put("homeDesign", safeBackupText(prefs.getString(NovaPreferences.Keys.HOME_DESIGN, "").orEmpty(), 80))
            .put("reducedMotion", prefs.getBoolean(NovaPreferences.Keys.REDUCED_MOTION, false))
            .put("voiceInputEnabled", prefs.getBoolean(NovaPreferences.Keys.VOICE_INPUT_ENABLED, true))
            .put("voiceSessionEnabled", prefs.getBoolean(NovaPreferences.Keys.VOICE_SESSION_ENABLED, false))
            .put("wakeWordEnabled", prefs.getBoolean(NovaPreferences.Keys.WAKE_WORD_ENABLED, false))
            .put("hasOnboarded", prefs.getBoolean(NovaPreferences.Keys.HAS_ONBOARDED, false))
            .put("responseStyle", safeBackupText(prefs.getString(NovaPreferences.Keys.RESPONSE_STYLE, "").orEmpty(), 80))
            .put("orbStyle", prefs.getString(NovaPreferences.Keys.ORB_STYLE, "SATURN"))
            .put("personality", prefs.getString(NovaPreferences.Keys.PERSONALITY, Personality.NORMAL.name))
            .put("language", prefs.getString(NovaPreferences.Keys.LANGUAGE, LanguagePreference.AUTO.name))
            .put("voiceName", safeBackupText(prefs.getString(NovaPreferences.Keys.VOICE_NAME, "Aoede").orEmpty(), 80))
            .put("speechSpeed", prefs.getFloat(NovaPreferences.Keys.SPEECH_SPEED, 1.0f).toDouble())
            .put("voiceVolume", prefs.getFloat(NovaPreferences.Keys.VOICE_VOLUME, 1.0f).toDouble())
            .put("aiProvider", prefs.getString(NovaPreferences.Keys.AI_PROVIDER, "GEMINI"))
            .put("repositoryAssistantName", safeBackupText(assistantSettings[stringPreferencesKey("assistant_name")].orEmpty(), 40))
            .put("repositoryPersonality", safeBackupText(assistantSettings[stringPreferencesKey("assistant_personality")].orEmpty(), 40))
            .put("repositoryLanguage", safeBackupText(assistantSettings[stringPreferencesKey("assistant_language")].orEmpty(), 40))
            .put("repositoryVoiceName", safeBackupText(assistantSettings[stringPreferencesKey("assistant_voice")].orEmpty(), 80))
        val personalDocuments = LocalKnowledgeDocumentStore(app).exportPersonalDocuments().getOrThrow()
        val documentsJson = JSONArray().apply {
            personalDocuments.forEach { document ->
                put(JSONObject()
                    .put("id", document.id)
                    .put("title", document.title)
                    .put("sourceLabel", document.sourceLabel)
                    .put("sourceUri", document.sourceUri)
                    .put("content", document.content)
                    .put("importedAt", document.importedAt))
            }
        }
        val expertEntries = ExpertProjectLibrary(app).exportForBackup().getOrThrow()
        val expertJson = JSONArray().apply { expertEntries.forEach { put(it.toJson()) } }
        val projectPlanStore = ProjectPlanStore(app)
        val projectPlansJson = projectPlanStore.exportJson().getOrThrow()
        val projectWorkflows = ProjectWorkflowStore(app).exportForBackup().getOrThrow()
        val workflowJson = JSONArray().apply {
            projectWorkflows.forEach { snapshot ->
                put(JSONObject()
                    .put("projectId", snapshot.projectId)
                    .put("state", snapshot.state.name)
                    .put("currentMilestoneId", snapshot.currentMilestoneId)
                    .put("completedMilestoneIds", JSONArray(snapshot.completedMilestoneIds))
                    .put("updatedAt", snapshot.updatedAt)
                    .put("message", snapshot.message)
                    .put("revision", snapshot.revision))
            }
        }
        val councilEvidence = CouncilEvidenceStore(app).exportForBackup().getOrThrow()
        val curriculumProgress = CurriculumProgressStore(app).exportProgressForBackup().toString()
        val appProfiles = AppProfileStore(app).exportForBackup().getOrThrow()
        val appProfilesJson = JSONArray().apply { appProfiles.forEach { put(it.toJson()) } }
        val operatorWorkflowCheckpoints = WorkflowCheckpointStore(app).exportForBackup().getOrThrow()
        val operatorWorkflowCheckpointsJson = JSONObject().apply {
            operatorWorkflowCheckpoints.toSortedMap().forEach { (key, value) -> put(key, value) }
        }
        val localMemoryRepository = UnifiedMemoryRepository(app)
        val personalMemoryRecords = localMemoryRepository.exportLocalRecordsForBackup().getOrThrow()
        val personalMemoryJson = JSONArray().apply {
            personalMemoryRecords.forEach { record ->
                put(JSONObject().put("key", record.key).put("value", record.value))
            }
        }
        val personalKnowledgeStore = PersonalKnowledgeStore(app)
        val personalKnowledgeBackup = personalKnowledgeStore.exportForBackup().getOrThrow()
        val akkpsBackupStore = AkkpsPortableBackupStore(app)
        val akkpsBackup = akkpsBackupStore.exportForBackup().getOrThrow()
        val mainBrainSchedulerStore = MainBrainSchedulerStore(app)
        val mainBrainTasksBackup = mainBrainSchedulerStore.exportForBackup().getOrThrow()
        val deviceUserRecordsStore = DeviceUserRecordsBackupStore(app)
        val deviceUserRecordsBackup = deviceUserRecordsStore.exportForBackup().getOrThrow()
        val peopleMemoryStore = PersonMemoryStore(app)
        val peopleMemoryRecords = peopleMemoryStore.exportForBackup().getOrThrow()
        val peopleMemoryJson = JSONArray().apply {
            peopleMemoryRecords.forEach { person ->
                put(JSONObject()
                    .put("id", person.id)
                    .put("name", person.name)
                    .put("relationship", person.relationship)
                    .put("notes", person.notes)
                    .put("consentedAt", person.consentedAt)
                    .put("updatedAt", person.updatedAt))
            }
        }
        val councilJson = JSONArray().apply {
            councilEvidence.toSortedMap().forEach { (key, value) ->
                put(JSONObject().put("key", key).put("value", value))
            }
        }
        requireJsonSize(personalMemoryJson.toString(), 300_000, "Personal memory records exceed the backup size budget.")
        requireJsonSize(personalKnowledgeBackup.toString(), 500_000, "Personal knowledge timeline, approved skills and routines exceed the backup size budget.")
        requireJsonSize(akkpsBackup.toString(), 400_000, "AKKPS plot boundaries and GPS drafts exceed the backup size budget.")
        requireJsonSize(mainBrainTasksBackup.toString(), 500_000, "Offline Main Brain task queue exceeds the backup size budget.")
        requireJsonSize(deviceUserRecordsBackup.toString(), 300_000, "People, care-log and task records exceed the backup size budget.")
        requireJsonSize(peopleMemoryJson.toString(), 250_000, "People Memory records exceed the backup size budget.")
        requireJsonSize(operatorWorkflowCheckpointsJson.toString(), 450_000, "App workflow checkpoints exceed the backup size budget.")
        requireJsonSize(appProfilesJson.toString(), 350_000, "Learned app profiles exceed the backup size budget. Remove unused profiles and retry.")
        requireJsonSize(documentsJson.toString(), 900_000, "Imported Personal Knowledge documents exceed the backup size budget. Remove older or larger documents and retry.")
        val payload = JSONObject()
            .put("schema", "shraddha-backup-v3")
            .put("coverageManifest", BackupCoverageManifest.create())
            .put("settings", settings)
            .put("createdAt", System.currentTimeMillis())
            .put("assistantName", app.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE).getString("assistant_name", "Shraddha AI").orEmpty().take(60))
            .put("knowledgeGraph", graphJson)
            .put("activeProject", app.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE).getString("active_project", "").orEmpty())
            .put("digitalTwin", JSONObject().put("name", twin.getString("name", "").orEmpty().take(80))
                .put("language", twin.getString("language", "Hindi").orEmpty().take(40))
                .put("style", twin.getString("style", "step-by-step").orEmpty().take(80)))
            .put("tasks", tasks)
            .put("dailyBriefingEnabled", planner.getBoolean("daily_briefing_enabled", false))
            .put("dailyResearchEnabled", planner.getBoolean(DailyBriefingResearchWorker.KEY_ENABLED, false))
            .put("dailyResearchTopics", safeBackupText(planner.getString(DailyBriefingResearchWorker.KEY_SAVED_TOPICS, "").orEmpty(), 1000))
            .put("conversationMemoryEnabled", memoryEnabled)
            .put("conversationRecap", if (memoryEnabled) safeBackupText(PersistentChatMemory.recap(app).orEmpty(), 4_000) else "")
            .put("voiceConversationMemory", voiceConversationMemoryBackup)
            .put("auditTrail", boundAuditExport(LocalAuditTrail(app).exportText().getOrThrow()))
            .put("personalKnowledgeDocuments", documentsJson)
            .put("expertStudioResults", expertJson)
            .put("projectLabPlans", projectPlansJson)
            .put("projectWorkflowCheckpoints", workflowJson)
            .put("multiAgentEvidence", councilJson)
            .put("curriculumProgress", curriculumProgress)
            .put("learnedAppProfiles", appProfilesJson)
            .put("personalMemoryRecords", personalMemoryJson)
            .put("personalKnowledgeRecords", personalKnowledgeBackup)
            .put("akkpsLocalRecords", akkpsBackup)
            .put("mainBrainOfflineTasks", mainBrainTasksBackup)
            .put("deviceUserRecords", deviceUserRecordsBackup)
            .put("peopleMemoryRecords", peopleMemoryJson)
            .put("operatorWorkflowCheckpoints", operatorWorkflowCheckpointsJson)
        BackupCoverageManifest.validatePayload(payload.getJSONObject("coverageManifest"), payload)
        val serialized = payload.toString()
        val serializedBytes = serialized.toByteArray(Charsets.UTF_8)
        try {
            require(serializedBytes.size <= 1_400_000) {
                "Complete backup exceeds the portable backup size limit. Remove older knowledge documents or evidence and retry."
            }
        } finally {
            serializedBytes.fill(0)
        }
        SecureBackupCodec.encrypt(serialized, passphrase)
    } finally {
        passphrase.fill('\u0000')
    }

    fun restore(envelope: String, passphrase: CharArray): Result<Unit> = try {
        runCatching {
        val decryptedPayload = if (envelope.trimStart().startsWith("{")) {
            // Preserve authenticated v2 JSON envelopes created by older app releases.
            EncryptedBackupCodec.decrypt(envelope, passphrase)
        } else {
            SecureBackupCodec.decrypt(envelope, passphrase)
        }
        val backup = JSONObject(decryptedPayload)
        val schema = backup.strictOptionalString("schema", "")
        require(schema in setOf("shraddha-backup-v2", "shraddha-backup-v3")) { "Unsupported backup schema" }
        // Older v2/v3 exports remain readable; new exports carry an explicit statement
        // of what is and is not portable so users are not misled about device migration.
        if (backup.has("coverageManifest")) {
            BackupCoverageManifest.validatePayload(
                backup.optJSONObject("coverageManifest")
                    ?: error("Backup coverage manifest is malformed."),
                backup
            )
        }
        // Reject malformed provenance metadata before any store is inspected or mutated.
        if (backup.has("createdAt") && !backup.isNull("createdAt")) {
            val createdAt = backup.strictOptionalLong("createdAt", 0L)
            require(createdAt > 0L && createdAt <= System.currentTimeMillis() + 86_400_000L) {
                "Backup creation timestamp must be a positive whole number and cannot be more than 24 hours in the future."
            }
        }
        val settingsValue = backup.opt("settings")
        require(settingsValue == null || settingsValue is JSONObject) { "Backup settings section is malformed." }
        val settings = settingsValue as? JSONObject ?: JSONObject()
        val assistantName = backup.strictOptionalString("assistantName", "Shraddha AI")
             .let { safeBackupText(it, 60) }.ifBlank { "Shraddha AI" }
        val userName = safeBackupText(settings.strictOptionalString("userName", "Friend"), 60).ifBlank { "Friend" }
        val themeMode = settings.strictOptionalString("themeMode", "DARK").uppercase().takeIf { it in setOf("DARK", "LIGHT", "SYSTEM") } ?: "DARK"
        val orbStyle = settings.strictOptionalString("orbStyle", "SATURN").uppercase().takeIf { it in setOf("SATURN", "CLASSIC", "ENERGY", "NEON", "AURA") } ?: "SATURN"
        val personality = Personality.fromString(settings.strictOptionalString("personality", Personality.NORMAL.name))
        val language = LanguagePreference.fromString(settings.strictOptionalString("language", LanguagePreference.AUTO.name))
        val voiceName = safeBackupText(settings.strictOptionalString("voiceName", "Aoede"), 80).ifBlank { "Aoede" }
        val speechSpeed = settings.strictOptionalDouble("speechSpeed", 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0.5f, 2.0f) ?: 1.0f
        val voiceVolume = settings.strictOptionalDouble("voiceVolume", 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0.1f, 1.0f) ?: 1.0f
        val aiProvider = settings.strictOptionalString("aiProvider", "GEMINI").uppercase().takeIf {
            it in setOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
        } ?: "GEMINI"
        val repositoryAssistantName = safeBackupText(settings.strictOptionalString("repositoryAssistantName", assistantName), 40).ifBlank { assistantName }
        val repositoryPersonality = Personality.fromString(
            settings.strictOptionalString("repositoryPersonality", personality.name)
        )
        val repositoryLanguage = LanguagePreference.fromString(
            settings.strictOptionalString("repositoryLanguage", language.name)
        )
        val repositoryVoiceName = safeBackupText(settings.strictOptionalString("repositoryVoiceName", voiceName), 80).ifBlank { voiceName }

        val graphValue = backup.opt("knowledgeGraph")
        require(graphValue is JSONObject) { "Backup knowledge graph section is malformed." }
        val graphJson = graphValue
        val graph = KnowledgeGraph()
        val nodes = graphJson.getJSONArray("nodes")
        val edges = graphJson.getJSONArray("edges")
        require(nodes.length() <= KnowledgeGraph.MAX_NODES) { "Too many knowledge nodes" }
        require(edges.length() <= KnowledgeGraph.MAX_EDGES) { "Too many knowledge relationships" }
        val graphNodeIds = hashSetOf<String>()
        for (i in 0 until nodes.length()) {
            val node = nodes.getJSONObject(i)
            val id = node.strictOptionalString("id", "")
            val label = node.strictOptionalString("label", "")
            val kind = node.strictOptionalString("kind", "Note")
            val note = node.strictOptionalString("note", "")
            val updatedAt = node.strictOptionalLong("updatedAt", 0L)
            require(id.isNotBlank() && id.length <= 120 && id == id.trim() &&
                isSafeBackupText(id, 120) && graphNodeIds.add(id)) {
                "Backup contains an invalid or duplicate knowledge node ID."
            }
            require(label.isNotBlank() && isSafeBackupText(label, 160) && label == label.trim() &&
                isSafeBackupText(kind, 40) && kind.length <= 40 && kind == kind.trim() &&
                isSafeBackupText(note, 1_000) && note.length <= 1_000 && updatedAt > 0L) {
                "Backup contains an invalid knowledge node."
            }
            graph.upsert(KnowledgeNode(id, label, kind, note, updatedAt))
        }
        val graphEdges = hashSetOf<KnowledgeEdge>()
        for (i in 0 until edges.length()) {
            val edge = edges.getJSONObject(i)
            val fromId = edge.strictOptionalString("fromId", "")
            val relation = edge.strictOptionalString("relation", "")
            val toId = edge.strictOptionalString("toId", "")
            require(fromId in graphNodeIds && toId in graphNodeIds && fromId != toId &&
                isSafeBackupText(relation, 60) && relation.isNotBlank() &&
                relation.length <= 60 && relation == relation.trim()) {
                "Backup contains an invalid knowledge relationship."
            }
            require(graphEdges.add(KnowledgeEdge(fromId, relation.trim(), toId))) {
                "Backup contains duplicate knowledge relationships."
            }
            graph.connect(fromId, relation, toId)
        }

        val project = backup.strictOptionalString("activeProject", "")
        require(project.length <= 50_000 && isSafeBackupText(project, 50_000)) {
            "Backup project data contains hidden control characters or exceeds the size limit."
        }
        if (project.isNotBlank()) JSONObject(project)
        val twinValue = backup.opt("digitalTwin")
        require(twinValue == null || twinValue is JSONObject) { "Backup digital twin section is malformed." }
        val twin = twinValue as? JSONObject ?: JSONObject()
        val twinName = safeBackupText(twin.strictOptionalString("name", ""), 80)
        val twinLanguage = safeBackupText(twin.strictOptionalString("language", "Hindi"), 40).ifBlank { "Hindi" }
        val twinStyle = safeBackupText(twin.strictOptionalString("style", "step-by-step"), 80).ifBlank { "step-by-step" }
        val taskRaw = backup.strictOptionalString("tasks", "[]")
        require(taskRaw.length <= 100_000)
        val sourceTasks = JSONArray(taskRaw)
        require(sourceTasks.length() <= 500) { "Backup contains too many tasks" }
        val cleanTasks = JSONArray()
        val ids = hashSetOf<Long>()
        for (i in 0 until sourceTasks.length()) {
            val task = sourceTasks.getJSONObject(i)
            val id = task.strictOptionalLong("id", 0L)
            val rawTitle = task.strictOptionalString("title", "")
            val rawNote = task.strictOptionalString("note", "")
            val title = rawTitle.trim()
            val dueAt = task.strictOptionalLong("dueAt", 0L)
            val done = task.strictOptionalBoolean("done", false)
            require(id > 0L && ids.add(id) && title.isNotBlank() && rawTitle.length <= 160 &&
                rawTitle.none { it.isISOControl() } && isSafeBackupText(rawTitle, 160) && dueAt > 0L) {
                "Backup contains an invalid task title or identifier."
            }
            require(rawNote.length <= 500 && isSafeBackupText(rawNote, 500)) {
                "Backup task note contains hidden control characters or is too long."
            }
            val note = rawNote
            cleanTasks.put(JSONObject().put("id", id).put("title", title).put("note", note)
                .put("dueAt", dueAt).put("done", done))
        }
        val recap = safeBackupText(backup.strictOptionalString("conversationRecap", ""), 4_000)
        require(recap.length <= 12_000) { "Conversation recap is too large" }
        val restoreMemoryEnabled = backup.strictOptionalBoolean("conversationMemoryEnabled", false)
        val hasVoiceConversationMemory = backup.has("voiceConversationMemory")
        val restoredVoiceConversationMemory = if (hasVoiceConversationMemory) {
            backup.optJSONObject("voiceConversationMemory")
                ?: error("Voice conversation memory backup section is malformed.")
        } else JSONObject()
        val hasAuditTrail = backup.has("auditTrail")
        val auditExport = backup.strictOptionalString("auditTrail", "")
        require(auditExport.length <= 80_000) { "Audit history is too large" }
        if (hasAuditTrail) LocalAuditTrail(app).validateExportText(auditExport).getOrThrow()
        val hasKnowledgeDocuments = backup.has("personalKnowledgeDocuments")
        val restoredKnowledgeDocuments = if (hasKnowledgeDocuments) {
            val array = backup.optJSONArray("personalKnowledgeDocuments")
                ?: error("Personal knowledge backup section is malformed.")
            require(array.length() <= 100) { "Backup contains too many personal knowledge documents." }
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                LocalKnowledgeDocumentStore.Document(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    sourceLabel = item.getString("sourceLabel"),
                    sourceUri = item.strictOptionalString("sourceUri", "").takeIf { it.isNotBlank() },
                    content = item.getString("content"),
                    importedAt = item.getLong("importedAt")
                )
            }
        } else emptyList()
        val hasExpertResults = backup.has("expertStudioResults")
        val restoredExpertEntries = if (hasExpertResults) {
            val array = backup.optJSONArray("expertStudioResults")
                ?: error("Expert Studio backup section is malformed.")
            require(array.length() <= 20) { "Backup contains too many Expert Studio results." }
            (0 until array.length()).map { index ->
                ExpertProjectLibrary.Entry.fromJson(array.getJSONObject(index))
            }
        } else emptyList()
        val hasProjectLabPlans = backup.has("projectLabPlans")
        val restoredProjectPlansJson = if (hasProjectLabPlans) backup.strictOptionalString("projectLabPlans", "") else ""
        val hasProjectWorkflows = backup.has("projectWorkflowCheckpoints")
        val restoredProjectWorkflows = if (hasProjectWorkflows) {
            val array = backup.optJSONArray("projectWorkflowCheckpoints")
                ?: error("Project Lab workflow backup section is malformed.")
            require(array.length() <= 20) { "Backup contains too many Project Lab workflow checkpoints." }
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val completed = item.optJSONArray("completedMilestoneIds") ?: JSONArray()
                ProjectWorkflowSnapshot(
                    projectId = item.getString("projectId"),
                    state = ProjectWorkflowState.valueOf(item.getString("state")),
                    currentMilestoneId = item.strictOptionalString("currentMilestoneId", "").takeIf { it.isNotBlank() && it != "null" },
                    completedMilestoneIds = (0 until completed.length()).map { completed.getString(it) },
                    updatedAt = item.getLong("updatedAt"),
                    message = item.strictOptionalString("message", "").take(1000),
                    revision = item.getLong("revision")
                )
            }
        } else emptyList()
        val hasCouncilEvidence = backup.has("multiAgentEvidence")
        val restoredCouncilEvidence = if (hasCouncilEvidence) {
            val array = backup.optJSONArray("multiAgentEvidence")
                ?: error("Multi-agent evidence backup section is malformed.")
            require(array.length() <= 1_000) { "Backup contains too many multi-agent evidence records." }
            buildMap {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val key = item.getString("key")
                    val value = item.getString("value")
                    require(put(key, value) == null) { "Backup contains duplicate multi-agent evidence keys." }
                }
            }
        } else emptyMap()
        val hasCurriculumProgress = backup.has("curriculumProgress")
        val restoredCurriculumProgress = if (hasCurriculumProgress) backup.strictOptionalString("curriculumProgress", "") else ""
        val hasOperatorWorkflowCheckpoints = backup.has("operatorWorkflowCheckpoints")
        val restoredOperatorWorkflowCheckpoints = if (hasOperatorWorkflowCheckpoints) {
            val source = backup.optJSONObject("operatorWorkflowCheckpoints")
                ?: error("App workflow checkpoint backup section is malformed.")
            require(source.length() <= 200) { "Backup contains too many app workflow checkpoints." }
            val records = linkedMapOf<String, String>()
            val keys = source.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = source.get(key)
                require(value is String) { "App workflow checkpoint record must be text." }
                records[key] = value
            }
            records
        } else emptyMap()
        val hasPersonalMemoryRecords = backup.has("personalMemoryRecords")
        val restoredPersonalMemoryRecords = if (hasPersonalMemoryRecords) {
            val array = backup.optJSONArray("personalMemoryRecords")
                ?: error("Personal memory backup section is malformed.")
            require(array.length() <= 100) { "Backup contains too many personal memory records." }
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                UnifiedMemoryRepository.MemoryRecord(item.getString("key"), item.getString("value"))
            }
        } else emptyList()
        val hasDeviceUserRecords = backup.has("deviceUserRecords")
        val restoredDeviceUserRecords = if (hasDeviceUserRecords) {
            backup.optJSONObject("deviceUserRecords") ?: error("Device user-record backup section is malformed.")
        } else JSONObject()
        val hasMainBrainOfflineTasks = backup.has("mainBrainOfflineTasks")
        val restoredMainBrainOfflineTasks = if (hasMainBrainOfflineTasks) {
            backup.optJSONArray("mainBrainOfflineTasks") ?: error("Offline Main Brain task backup section is malformed.")
        } else JSONArray()
        val hasAkkpsLocalRecords = backup.has("akkpsLocalRecords")
        val restoredAkkpsLocalRecords = if (hasAkkpsLocalRecords) {
            backup.optJSONObject("akkpsLocalRecords") ?: error("AKKPS local backup section is malformed.")
        } else JSONObject()
        val hasPersonalKnowledgeRecords = backup.has("personalKnowledgeRecords")
        val restoredPersonalKnowledge = if (hasPersonalKnowledgeRecords) {
            backup.optJSONObject("personalKnowledgeRecords")
                ?: error("Personal knowledge records backup section is malformed.")
        } else JSONObject()
        val hasPeopleMemoryRecords = backup.has("peopleMemoryRecords")
        val restoredPeopleMemoryRecords = if (hasPeopleMemoryRecords) {
            val array = backup.optJSONArray("peopleMemoryRecords")
                ?: error("People Memory backup section is malformed.")
            require(array.length() <= 200) { "Backup contains too many People Memory records." }
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val id = item.opt("id")
                val name = item.opt("name")
                val relationship = item.opt("relationship")
                val notes = item.opt("notes")
                val consentedAt = item.opt("consentedAt")
                val updatedAt = item.opt("updatedAt")
                require(id is String && name is String &&
                    (relationship == null || relationship is String) &&
                    (notes == null || notes is String) &&
                    consentedAt is Number && updatedAt is Number) {
                    "People Memory backup record contains fields with invalid types."
                }
                fun exactLong(value: Number): Long =
                    BigDecimal(value.toString()).longValueExact()
                PersonMemoryStore.Person(
                    id = id,
                    name = name,
                    relationship = relationship as? String ?: "",
                    notes = notes as? String ?: "",
                    consentedAt = exactLong(consentedAt),
                    updatedAt = exactLong(updatedAt)
                )
            }
        } else emptyList()
        val hasLearnedAppProfiles = backup.has("learnedAppProfiles")
        val restoredAppProfiles = if (hasLearnedAppProfiles) {
            val array = backup.optJSONArray("learnedAppProfiles")
                ?: error("Learned app profiles backup section is malformed.")
            require(array.length() <= 100) { "Backup contains too many learned app profiles." }
            (0 until array.length()).map { index ->
                AppTrainingProfile.fromJson(array.getJSONObject(index))
            }
        } else emptyList()

        // Validate every optional encrypted section before changing any user data.
        val knowledgeStore = LocalKnowledgeDocumentStore(app)
        val expertLibrary = ExpertProjectLibrary(app)
        val projectPlans = ProjectPlanStore(app)
        val workflowStore = ProjectWorkflowStore(app)
        val councilStore = CouncilEvidenceStore(app)
        val curriculumStore = CurriculumProgressStore(app)
        val appProfileStore = AppProfileStore(app)
        val workflowCheckpointStore = WorkflowCheckpointStore(app)
        val localMemoryRepository = UnifiedMemoryRepository(app)
        val peopleMemoryStore = PersonMemoryStore(app)
        val personalKnowledgeStore = PersonalKnowledgeStore(app)
        val akkpsBackupStore = AkkpsPortableBackupStore(app)
        if (hasVoiceConversationMemory) ConversationMemory.validateBackup(restoredVoiceConversationMemory).getOrThrow()
        val mainBrainSchedulerStore = MainBrainSchedulerStore(app)
        val deviceUserRecordsStore = DeviceUserRecordsBackupStore(app)
        if (hasDeviceUserRecords) deviceUserRecordsStore.validateBackup(restoredDeviceUserRecords).getOrThrow()
        if (hasMainBrainOfflineTasks) mainBrainSchedulerStore.validateBackup(restoredMainBrainOfflineTasks).getOrThrow()
        if (hasAkkpsLocalRecords) akkpsBackupStore.validateBackup(restoredAkkpsLocalRecords).getOrThrow()
        if (hasPersonalKnowledgeRecords) personalKnowledgeStore.validateBackup(restoredPersonalKnowledge).getOrThrow()
        if (hasPersonalMemoryRecords) localMemoryRepository.validateBackupRecords(restoredPersonalMemoryRecords).getOrThrow()
        if (hasPeopleMemoryRecords) peopleMemoryStore.validateBackupRecords(restoredPeopleMemoryRecords).getOrThrow()
        if (hasOperatorWorkflowCheckpoints) workflowCheckpointStore.validateBackupRecords(restoredOperatorWorkflowCheckpoints).getOrThrow()
        if (hasLearnedAppProfiles) appProfileStore.validateBackupProfiles(restoredAppProfiles).getOrThrow()
        if (hasKnowledgeDocuments) knowledgeStore.validatePersonalDocuments(restoredKnowledgeDocuments).getOrThrow()
        if (hasExpertResults) expertLibrary.validateBackupEntries(restoredExpertEntries).getOrThrow()
        if (hasProjectLabPlans) projectPlans.validateJsonBackup(restoredProjectPlansJson).getOrThrow()
        if (hasProjectWorkflows) {
            workflowStore.validateBackupSnapshots(restoredProjectWorkflows).getOrThrow()
            val milestoneIndex = if (hasProjectLabPlans) {
                projectPlans.milestoneIdsFromBackup(restoredProjectPlansJson).getOrThrow()
            } else {
                projectPlans.loadAll().getOrThrow().associate { plan -> plan.id to plan.milestones.map { it.id }.toSet() }
            }
            restoredProjectWorkflows.forEach { checkpoint ->
                val milestoneIds = milestoneIndex[checkpoint.projectId]
                    ?: error("Project Lab workflow backup references a project that is not present in the restored plan library.")
                require(checkpoint.completedMilestoneIds.all { it in milestoneIds } &&
                    (checkpoint.currentMilestoneId == null || checkpoint.currentMilestoneId in milestoneIds)) {
                    "Project Lab workflow checkpoint references a milestone that is not present in its plan."
                }
            }
        }
        if (hasCouncilEvidence) councilStore.validateBackupRecords(restoredCouncilEvidence).getOrThrow()
        if (hasCurriculumProgress) curriculumStore.validateProgressBackup(restoredCurriculumProgress).getOrThrow()

        // Snapshot every affected store before the first mutation so a failed restore can roll back.
        val oldGraph = PersistentKnowledgeGraph(app).load().getOrThrow()
        val planner = app.getSharedPreferences("shraddha_task_planner", Context.MODE_PRIVATE)
        val projectPrefs = app.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = app.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val novaPrefs = app.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val oldPlanner = planner.all.toMap()
        val oldProjectPrefs = projectPrefs.all.toMap()
        val oldTwinPrefs = twinPrefs.all.toMap()
        val oldNovaPrefs = novaPrefs.all.toMap()
        val oldAssistantSettings = runBlocking(Dispatchers.IO) { app.assistantDataStore.data.first() }
        val oldMemoryEnabled = PersistentChatMemory.isEnabled(app)
        val oldMemoryRecap = PersistentChatMemory.recap(app).orEmpty()
        val oldVoiceConversationMemory = if (hasVoiceConversationMemory) ConversationMemory.exportForBackup(app) else JSONObject()
        val auditTrail = LocalAuditTrail(app)
        val oldAuditSnapshot = if (hasAuditTrail) auditTrail.snapshotForRollback().getOrThrow() else ""
        val oldKnowledgeDocuments = if (hasKnowledgeDocuments) knowledgeStore.exportPersonalDocuments().getOrThrow() else emptyList()
        val oldExpertEntries = if (hasExpertResults) expertLibrary.exportForBackup().getOrThrow() else emptyList()
        val oldProjectPlansJson = if (hasProjectLabPlans) projectPlans.exportJson().getOrThrow() else ""
        val oldProjectWorkflows = if (hasProjectWorkflows) workflowStore.exportForBackup().getOrThrow() else emptyList()
        val oldCouncilEvidence = if (hasCouncilEvidence) councilStore.exportForBackup().getOrThrow() else emptyMap()
        val oldCurriculumProgress = if (hasCurriculumProgress) curriculumStore.exportProgressForBackup().toString() else ""
        val oldAppProfiles = if (hasLearnedAppProfiles) appProfileStore.exportForBackup().getOrThrow() else emptyList()
        val oldPersonalMemoryRecords = if (hasPersonalMemoryRecords) localMemoryRepository.exportLocalRecordsForBackup().getOrThrow() else emptyList()
        val oldPeopleMemoryRecords = if (hasPeopleMemoryRecords) peopleMemoryStore.snapshotForRollback().getOrThrow() else null
        val oldPersonalKnowledge = if (hasPersonalKnowledgeRecords) personalKnowledgeStore.exportForBackup().getOrThrow() else JSONObject()
        val oldAkkpsLocalRecords = if (hasAkkpsLocalRecords) akkpsBackupStore.exportForBackup().getOrThrow() else JSONObject()
        val oldMainBrainOfflineTasks = if (hasMainBrainOfflineTasks) mainBrainSchedulerStore.snapshotForRollback().getOrThrow() else JSONArray()
        val oldDeviceUserRecords = if (hasDeviceUserRecords) deviceUserRecordsStore.exportForBackup().getOrThrow() else JSONObject()
        val oldOperatorWorkflowCheckpoints = if (hasOperatorWorkflowCheckpoints) workflowCheckpointStore.exportForBackup().getOrThrow() else emptyMap()

        try {
        // A restore is a security boundary: stop any live capture before replacing preferences.
        // The microphone and wake-word listener are never restarted automatically after restore.
        VoiceSessionManager.stop()
        PersistentKnowledgeGraph(app).save(graph).getOrThrow()
        val oldTasks = JSONArray(planner.getString("tasks", "[]") ?: "[]")
        cancelTaskAlarms(oldTasks)
        val researchTopics = safeBackupText(backup.strictOptionalString("dailyResearchTopics", ""), 1_000).replace(Regex("\\s+"), " ")
        val researchEnabled = backup.strictOptionalBoolean("dailyResearchEnabled", false) && researchTopics.isNotBlank()
        val plannerEditor = planner.edit().putString("tasks", cleanTasks.toString())
        if (backup.has("dailyBriefingEnabled")) {
            plannerEditor.putBoolean("daily_briefing_enabled", backup.strictOptionalBoolean("dailyBriefingEnabled", false))
        }
        if (backup.has("dailyResearchEnabled") || backup.has("dailyResearchTopics")) {
            plannerEditor.putBoolean(DailyBriefingResearchWorker.KEY_ENABLED, researchEnabled)
                .putString(DailyBriefingResearchWorker.KEY_SAVED_TOPICS, researchTopics)
            if (researchEnabled) plannerEditor.putBoolean("daily_briefing_enabled", true)
        }
        check(plannerEditor.commit()) { "Could not restore task planner data" }
        val projectEditor = projectPrefs.edit()
        if (project.isBlank()) projectEditor.remove("active_project") else projectEditor.putString("active_project", project)
        check(projectEditor.commit()) { "Could not restore project data" }
        check(app.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE).edit()
            .putString("name", twinName)
            .putString("language", twinLanguage)
            .putString("style", twinStyle).commit()) { "Could not restore digital twin settings" }
        check(app.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE).edit()
            .putString(NovaPreferences.Keys.ASSISTANT_NAME, assistantName)
            .putString(NovaPreferences.Keys.USER_NAME, userName)
            .putString(NovaPreferences.Keys.THEME_MODE, themeMode)
            .putString(NovaPreferences.Keys.HOME_DESIGN, safeBackupText(settings.strictOptionalString("homeDesign", ""), 80))
            .putBoolean(NovaPreferences.Keys.REDUCED_MOTION, settings.strictOptionalBoolean("reducedMotion", false))
            .putBoolean(NovaPreferences.Keys.VOICE_INPUT_ENABLED, settings.strictOptionalBoolean("voiceInputEnabled", true))
            .putBoolean(NovaPreferences.Keys.VOICE_SESSION_ENABLED, false) // Never auto-start microphone capture during restore.
            .putBoolean(NovaPreferences.Keys.WAKE_WORD_ENABLED, false) // Re-enable wake word manually after reviewing permissions.
            .putBoolean(NovaPreferences.Keys.HAS_ONBOARDED, settings.strictOptionalBoolean("hasOnboarded", true))
            .putString(NovaPreferences.Keys.RESPONSE_STYLE, safeBackupText(settings.strictOptionalString("responseStyle", ""), 80))
            .putString(NovaPreferences.Keys.ORB_STYLE, orbStyle)
            .putString(NovaPreferences.Keys.PERSONALITY, personality.name)
            .putString(NovaPreferences.Keys.LANGUAGE, language.name)
            .putString(NovaPreferences.Keys.VOICE_NAME, voiceName)
            .putFloat(NovaPreferences.Keys.SPEECH_SPEED, speechSpeed)
            .putFloat(NovaPreferences.Keys.VOICE_VOLUME, voiceVolume)
            .putString(NovaPreferences.Keys.AI_PROVIDER, aiProvider)
            .commit()) { "Could not restore assistant preferences" }
        runBlocking(Dispatchers.IO) {
            PersonalityRepository.setAssistantName(app, repositoryAssistantName)
            PersonalityRepository.setPersonality(app, repositoryPersonality)
            PersonalityRepository.setLanguage(app, repositoryLanguage)
            PersonalityRepository.setVoiceName(app, repositoryVoiceName)
        }
        if (restoreMemoryEnabled) {
            PersistentChatMemory.setEnabled(app, true)
            if (recap.isNotBlank()) PersistentChatMemory.restore(app, recap).getOrThrow()
            else check(PersistentChatMemory.clear(app)) { "Could not clear empty restored conversation memory." }
        } else {
            PersistentChatMemory.setEnabled(app, false)
            check(PersistentChatMemory.clear(app)) { "Could not clear disabled conversation memory." }
        }
        if (hasVoiceConversationMemory) {
            ConversationMemory.restoreFromBackup(app, restoredVoiceConversationMemory).getOrThrow()
        }
        if (hasAuditTrail) LocalAuditTrail(app).restoreExportText(auditExport).getOrThrow()
        if (hasKnowledgeDocuments) knowledgeStore.restorePersonalDocuments(restoredKnowledgeDocuments).getOrThrow()
        if (hasExpertResults) expertLibrary.restoreFromBackup(restoredExpertEntries).getOrThrow()
        if (hasProjectLabPlans) projectPlans.restoreJsonFromBackup(restoredProjectPlansJson).getOrThrow()
        if (hasProjectWorkflows) {
            val restoredPlans = projectPlans.loadAll().getOrThrow().associateBy { it.id }
            restoredProjectWorkflows.forEach { checkpoint ->
                val plan = restoredPlans[checkpoint.projectId]
                    ?: error("Project Lab workflow backup references a project that is not present in the restored plan library.")
                val milestoneIds = plan.milestones.map { it.id }.toSet()
                require(checkpoint.completedMilestoneIds.all { it in milestoneIds } &&
                    (checkpoint.currentMilestoneId == null || checkpoint.currentMilestoneId in milestoneIds)) {
                    "Project Lab workflow checkpoint references a milestone that is not present in its plan."
                }
            }
            workflowStore.restoreFromBackup(restoredProjectWorkflows).getOrThrow()
        }
        if (hasCouncilEvidence) councilStore.restoreFromBackup(restoredCouncilEvidence).getOrThrow()
        if (hasCurriculumProgress) curriculumStore.restoreProgressFromBackup(restoredCurriculumProgress).getOrThrow()
        if (hasLearnedAppProfiles) appProfileStore.restoreFromBackup(restoredAppProfiles).getOrThrow()
        if (hasPersonalMemoryRecords) localMemoryRepository.restoreLocalRecordsFromBackup(restoredPersonalMemoryRecords).getOrThrow()
        if (hasDeviceUserRecords) deviceUserRecordsStore.restoreFromBackup(restoredDeviceUserRecords).getOrThrow()
        if (hasMainBrainOfflineTasks) {
            mainBrainSchedulerStore.restoreFromBackup(restoredMainBrainOfflineTasks).getOrThrow()
            MainBrainSchedulerRuntime.reloadFromStore(app)
        }
        if (hasAkkpsLocalRecords) akkpsBackupStore.restoreFromBackup(restoredAkkpsLocalRecords).getOrThrow()
        if (hasPersonalKnowledgeRecords) personalKnowledgeStore.restoreFromBackup(restoredPersonalKnowledge).getOrThrow()
        if (hasPeopleMemoryRecords) peopleMemoryStore.restoreFromBackup(restoredPeopleMemoryRecords).getOrThrow()
        if (hasOperatorWorkflowCheckpoints) workflowCheckpointStore.restoreFromBackup(restoredOperatorWorkflowCheckpoints).getOrThrow()
        ReminderBootReceiver.restoreOrThrow(app)
        LocalAuditTrail(app).append("backup_restore", "completed", "encrypted user-selected backup").getOrThrow()
        } catch (restoreFailure: Exception) {
            // Attempt every rollback independently, but never hide a rollback failure.
            // The caller must know whether recovery was complete or needs manual attention.
            val rollbackFailures = mutableListOf<String>()
            fun rollbackStep(label: String, action: () -> Unit) {
                try {
                    action()
                } catch (rollbackError: Exception) {
                    rollbackFailures += "$label: ${rollbackError.message ?: rollbackError::class.java.simpleName}"
                }
            }

            rollbackStep("knowledge graph") { PersistentKnowledgeGraph(app).save(oldGraph).getOrThrow() }
            rollbackStep("task planner preferences") { restorePreferences(planner, oldPlanner) }
            rollbackStep("project preferences") { restorePreferences(projectPrefs, oldProjectPrefs) }
            rollbackStep("digital twin preferences") { restorePreferences(twinPrefs, oldTwinPrefs) }
            rollbackStep("assistant preferences") { restorePreferences(novaPrefs, oldNovaPrefs) }
            rollbackStep("assistant DataStore") {
                runBlocking(Dispatchers.IO) {
                    app.assistantDataStore.edit { preferences ->
                        preferences.clear()
                        @Suppress("UNCHECKED_CAST")
                        oldAssistantSettings.asMap().forEach { (key, value) ->
                            preferences[key as androidx.datastore.preferences.core.Preferences.Key<Any>] = value
                        }
                    }
                    VoiceSessionManager.refreshInstructions(app)
                }
            }
            if (hasVoiceConversationMemory) rollbackStep("voice conversation history") {
                ConversationMemory.restoreFromBackup(app, oldVoiceConversationMemory).getOrThrow()
            }
            rollbackStep("conversation memory") {
                if (oldMemoryEnabled) {
                    PersistentChatMemory.setEnabled(app, true)
                    if (oldMemoryRecap.isNotBlank()) PersistentChatMemory.restore(app, oldMemoryRecap).getOrThrow()
                    else check(PersistentChatMemory.clear(app)) { "Could not restore the previous empty conversation memory." }
                } else {
                    PersistentChatMemory.setEnabled(app, false)
                    check(PersistentChatMemory.clear(app)) { "Could not restore disabled conversation memory." }
                }
            }
            if (hasAuditTrail) rollbackStep("audit history") { auditTrail.restoreSnapshotForRollback(oldAuditSnapshot).getOrThrow() }
            rollbackStep("restored task alarms") { cancelTaskAlarms(cleanTasks) }
            if (hasKnowledgeDocuments) rollbackStep("personal knowledge documents") { knowledgeStore.restorePersonalDocuments(oldKnowledgeDocuments).getOrThrow() }
            if (hasExpertResults) rollbackStep("Expert Studio results") { expertLibrary.restoreFromBackup(oldExpertEntries).getOrThrow() }
            if (hasProjectLabPlans) rollbackStep("Project Lab plans") { projectPlans.restoreJsonFromBackup(oldProjectPlansJson).getOrThrow() }
            if (hasProjectWorkflows) rollbackStep("Project Lab workflows") { workflowStore.restoreFromBackup(oldProjectWorkflows).getOrThrow() }
            if (hasCouncilEvidence) rollbackStep("multi-agent evidence") { councilStore.restoreFromBackup(oldCouncilEvidence).getOrThrow() }
            if (hasCurriculumProgress) rollbackStep("curriculum progress") { curriculumStore.restoreProgressFromBackup(oldCurriculumProgress).getOrThrow() }
            if (hasLearnedAppProfiles) rollbackStep("learned app profiles") { appProfileStore.restoreFromBackup(oldAppProfiles).getOrThrow() }
            if (hasPersonalMemoryRecords) rollbackStep("personal memory records") { localMemoryRepository.restoreLocalRecordsFromBackup(oldPersonalMemoryRecords).getOrThrow() }
            if (hasDeviceUserRecords) rollbackStep("device people/care/task records") { deviceUserRecordsStore.restoreFromBackup(oldDeviceUserRecords).getOrThrow() }
            if (hasMainBrainOfflineTasks) rollbackStep("offline Main Brain task queue") {
                mainBrainSchedulerStore.restoreSnapshotForRollback(oldMainBrainOfflineTasks).getOrThrow()
                MainBrainSchedulerRuntime.reloadFromStore(app, resumeSafeCouncil = true)
            }
            if (hasAkkpsLocalRecords) rollbackStep("AKKPS local plot records") { akkpsBackupStore.restoreFromBackup(oldAkkpsLocalRecords).getOrThrow() }
            if (hasPersonalKnowledgeRecords) rollbackStep("personal knowledge records") { personalKnowledgeStore.restoreFromBackup(oldPersonalKnowledge).getOrThrow() }
            if (hasPeopleMemoryRecords) rollbackStep("People Memory records and local consent") { peopleMemoryStore.restoreSnapshotForRollback(oldPeopleMemoryRecords!!).getOrThrow() }
            if (hasOperatorWorkflowCheckpoints) rollbackStep("operator workflow checkpoints") { workflowCheckpointStore.restoreFromBackup(oldOperatorWorkflowCheckpoints).getOrThrow() }
            rollbackStep("original reminder schedules") { ReminderBootReceiver.restoreOrThrow(app) }

            val rollbackSummary = if (rollbackFailures.isEmpty()) {
                "Previous data was restored successfully."
            } else {
                "Rollback was incomplete: " + rollbackFailures.joinToString("; ")
            }
            throw IllegalStateException(
                "Backup restore failed. $rollbackSummary",
                restoreFailure
            )
        }
        }
    } finally {
        passphrase.fill('\u0000')
    }

    private fun requireJsonSize(value: String, maxBytes: Int, message: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        try {
            require(bytes.size <= maxBytes) { message }
        } finally {
            bytes.fill(0)
        }
    }

    /** Keeps complete, newest audit rows within the UTF-8 byte budget. */
    private fun boundAuditExport(raw: String, maxBytes: Int = 80_000): String {
        val rawBytes = raw.toByteArray(Charsets.UTF_8)
        try {
            if (rawBytes.size <= maxBytes) return raw
        } finally {
            rawBytes.fill(0)
        }
        val rows = raw.lineSequence().filter { it.isNotBlank() }.toList()
        val retained = ArrayDeque<String>()
        var total = 0
        for (row in rows.asReversed()) {
            val rowBytes = row.toByteArray(Charsets.UTF_8)
            try {
                val added = rowBytes.size + if (retained.isEmpty()) 0 else 1
                if (total + added > maxBytes) break
                retained.addFirst(row)
                total += added
            } finally {
                rowBytes.fill(0)
            }
        }
        return retained.joinToString("\n")
    }

    private fun cancelTaskAlarms(tasks: JSONArray) {
        for (index in 0 until tasks.length()) {
            val id = tasks.optJSONObject(index)?.optLong("id") ?: continue
            ReminderAlarmScheduler.cancel(app, id)
        }
    }


    private fun restorePreferences(
        preferences: android.content.SharedPreferences,
        snapshot: Map<String, *>
    ) {
        val editor = preferences.edit().clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> error("Unsupported preference value while rolling back: $key")
            }
        }
        check(editor.commit()) { "Could not roll back preferences: ${preferences.javaClass.simpleName}" }
    }

}

private fun JSONObject.strictOptionalString(key: String, default: String): String {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is String) { "Backup field '$key' must be text." }
    return value
}

private fun JSONObject.strictOptionalLong(key: String, default: Long): Long {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is Number) { "Backup field '$key' must be numeric." }
    return try {
        BigDecimal(value.toString()).longValueExact()
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Backup field '$key' must be a whole number within the supported range.")
    } catch (_: NumberFormatException) {
        throw IllegalArgumentException("Backup field '$key' must be a whole number.")
    }
}

private fun JSONObject.strictOptionalDouble(key: String, default: Double): Double {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is Number) { "Backup field '$key' must be numeric." }
    return value.toDouble().also { require(it.isFinite()) { "Backup field '$key' must be finite." } }
}

private fun JSONObject.strictOptionalBoolean(key: String, default: Boolean): Boolean {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is Boolean) { "Backup field '$key' must be boolean." }
    return value
}
