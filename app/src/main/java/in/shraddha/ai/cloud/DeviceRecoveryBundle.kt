package `in`.shraddha.ai.cloud

import java.math.BigDecimal

import android.content.Context
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.brain.SecureMemoryVault
import `in`.shraddha.ai.operator.learning.AppTrainingProfile
import `in`.shraddha.ai.operator.learning.AppProfileStore
import `in`.shraddha.ai.operator.learning.WorkflowCheckpoint
import `in`.shraddha.ai.operator.learning.WorkflowCheckpointPolicy
import `in`.shraddha.ai.future.ExpertProjectLibrary
import `in`.shraddha.ai.future.KnowledgeGraph
import `in`.shraddha.ai.future.KnowledgeGraphCodec
import `in`.shraddha.ai.future.KnowledgeNode
import `in`.shraddha.ai.future.PersistentKnowledgeGraph
import org.json.JSONArray
import org.json.JSONObject

/** Captures and restores explicitly selected, app-managed data; biometric templates are excluded. */
object DeviceRecoveryBundle {
    private val prefixes = setOf(
        "person_directory",
        "kids_profile",
        "kids_care_log",
        "task_inbox",
        "workflow_checkpoint_",
        "app_profile_",
        "expert_project_library"
    )
    private val legacyV1Keys = setOf(
        "person_directory", "kids_profile", "kids_care_log", "task_inbox",
        "workflow_checkpoint", "active_project", "digital_twin"
    )
    private const val MAX_BUNDLE_CHARS = 1_400_000

    data class Preview(
        val version: Int,
        val recordCount: Int,
        val appProfileCount: Int,
        val workflowCheckpointCount: Int,
        val expertProjectCount: Int,
        val hasMemory: Boolean,
        val hasActiveProject: Boolean,
        val hasKnowledgeGraph: Boolean
    )

    private data class Parsed(
        val version: Int,
        val records: Map<String, String>,
        val memory: String,
        val activeProject: String,
        val digitalTwin: JSONObject,
        val knowledgeGraph: String
    )

    fun capture(context: Context, maxCharacters: Int = 100_000): Result<String> = runCatching {
        require(maxCharacters in 100_000..MAX_BUNDLE_CHARS) { "Recovery bundle size limit is invalid" }
        val app = context.applicationContext
        val store = EncryptedFeatureStore(app)
        // Migrate any older plaintext app-training profiles before taking the encrypted snapshot.
        AppProfileStore(app).all()
        ExpertProjectLibrary(app).load().getOrThrow()
        val records = store.getAllWithPrefixes(prefixes).getOrThrow()
        val memory = SecureMemoryVault(app).load().getOrThrow()
        val project = app.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
            .getString("active_project", "").orEmpty()
        // Export the current encrypted graph, migrating any legacy SharedPreferences data first.
        val graph = KnowledgeGraphCodec.encode(PersistentKnowledgeGraph(app).load().getOrThrow())
        val twinPrefs = app.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val twin = JSONObject()
            .put("name", twinPrefs.getString("name", "").orEmpty())
            .put("language", twinPrefs.getString("language", "Hindi").orEmpty())
            .put("style", twinPrefs.getString("style", "step-by-step").orEmpty())
        val items = JSONObject()
        records.toSortedMap().forEach { (key, value) -> items.put(key, value) }
        val bundle = JSONObject()
            .put("version", 3)
            .put("schema", "shraddha-device-recovery-v3")
            .put("createdAt", System.currentTimeMillis())
            .put("items", items)
            .put("memory", memory)
            .put("preferences", JSONObject().put("activeProject", project).put("digitalTwin", twin).put("knowledgeGraph", graph))
            .toString()
        val encoded = bundle.toByteArray(Charsets.UTF_8)
        try {
            require(encoded.size <= maxCharacters) {
                "Selected recovery bundle exceeds the configured ${maxCharacters}-byte limit; remove older records first."
            }
        } finally {
            encoded.fill(0)
        }
        bundle
    }

    fun preview(raw: String): Result<Preview> = runCatching {
        val parsed = parse(raw)
        Preview(
            version = parsed.version,
            recordCount = parsed.records.size,
            appProfileCount = parsed.records.keys.count { it.startsWith("app_profile_") },
            workflowCheckpointCount = parsed.records.keys.count { it.startsWith("workflow_checkpoint_") },
            expertProjectCount = parsed.records["expert_project_library"]?.let { JSONArray(it).length() } ?: 0,
            hasMemory = parsed.memory.isNotBlank(),
            hasActiveProject = parsed.activeProject.isNotBlank(),
            hasKnowledgeGraph = decodeKnowledgeGraph(parsed.version, parsed.knowledgeGraph).let {
                it.allNodes().isNotEmpty() || it.allEdges().isNotEmpty()
            }
        )
    }

    fun restore(context: Context, raw: String): Result<Preview> = runCatching {
        val app = context.applicationContext
        val parsed = parse(raw)
        val restoredGraph = decodeKnowledgeGraph(parsed.version, parsed.knowledgeGraph)
        val store = EncryptedFeatureStore(app)
        val memoryVault = SecureMemoryVault(app)
        // Migrate legacy profiles first so a restore replaces, rather than merges with, them.
        AppProfileStore(app).all()
        ExpertProjectLibrary(app).load().getOrThrow()

        // Capture the old local state first. If any target write fails, best-effort rollback
        // restores every collection and preference rather than leaving a silent partial restore.
        val oldRecords = store.getAllWithPrefixes(prefixes).getOrThrow()
        val oldMemory = memoryVault.load().getOrThrow()
        val projectPrefs = app.getSharedPreferences("shraddha_projects", Context.MODE_PRIVATE)
        val twinPrefs = app.getSharedPreferences("shraddha_digital_twin", Context.MODE_PRIVATE)
        val graphPrefs = app.getSharedPreferences("shraddha_knowledge_graph", Context.MODE_PRIVATE)
        val graphStore = PersistentKnowledgeGraph(app)
        val oldGraphModel = graphStore.load().getOrThrow()
        val localMemoryPrefs = app.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val oldProject = projectPrefs.getString("active_project", "").orEmpty()
        val oldTwin = JSONObject()
            .put("name", twinPrefs.getString("name", "").orEmpty())
            .put("language", twinPrefs.getString("language", "Hindi").orEmpty())
            .put("style", twinPrefs.getString("style", "step-by-step").orEmpty())
        val oldMirrorMemory = localMemoryPrefs.getString("notes", "").orEmpty()
        val oldGraphPrefs = graphPrefs.all.toMap()

        val safeRecords = parsed.records.mapValues { (key, rawValue) ->
            if (!key.startsWith("workflow_checkpoint_")) rawValue
            else {
                val checkpoint = JSONObject(rawValue)
                if (checkpoint.optString("state") == "EXECUTING") {
                    // An in-flight UI action may have completed before the old device stopped.
                    // Do not make that checkpoint resumable on the replacement device.
                    checkpoint.put("state", "FAILED")
                        .put("updatedAt", System.currentTimeMillis())
                        .put("expectedText", "")
                        .put("beforeScreenFingerprint", "")
                        .put("expectedTextAbsentBefore", false)
                }
                checkpoint.toString()
            }
        }

        try {
            // Recovery must not leave an old live microphone session running against replaced state.
            VoiceSessionManager.stop()
            store.replaceAllWithPrefixes(safeRecords, prefixes).getOrThrow()
            check(writeProject(projectPrefs, parsed.activeProject)) { "Could not restore active project preferences" }
            check(writeTwin(twinPrefs, parsed.digitalTwin)) { "Could not restore digital twin preferences" }
            graphStore.save(restoredGraph).getOrThrow()
            check(graphPrefs.edit().remove("nodes").commit()) { "Could not clear migrated legacy knowledge graph" }
            if (parsed.memory.isBlank()) {
                check(memoryVault.clear()) { "Could not clear local encrypted memory" }
                check(localMemoryPrefs.edit().remove("notes").commit()) { "Could not clear local memory mirror" }
            } else {
                memoryVault.save(parsed.memory).getOrThrow()
                check(localMemoryPrefs.edit().putString("notes", parsed.memory).commit()) { "Could not update local memory mirror" }
            }
        } catch (restoreFailure: Exception) {
            // Try every rollback independently. A failed store must not prevent the remaining
            // snapshots from being restored, and the caller must see any incomplete recovery.
            val rollbackFailures = mutableListOf<String>()
            fun rollbackStep(label: String, action: () -> Unit) {
                try {
                    action()
                } catch (rollbackError: Exception) {
                    rollbackFailures += "$label: ${rollbackError.message ?: rollbackError::class.java.simpleName}"
                }
            }

            rollbackStep("recovery records") { store.replaceAllWithPrefixes(oldRecords, prefixes).getOrThrow() }
            rollbackStep("active project") {
                check(writeProject(projectPrefs, oldProject)) { "Could not restore active project preferences" }
            }
            rollbackStep("digital twin") {
                check(writeTwin(twinPrefs, oldTwin)) { "Could not restore digital twin preferences" }
            }
            rollbackStep("knowledge graph") { graphStore.save(oldGraphModel).getOrThrow() }
            rollbackStep("legacy graph preferences") { restorePreferences(graphPrefs, oldGraphPrefs) }
            rollbackStep("local memory") {
                if (oldMemory.isBlank()) check(memoryVault.clear()) { "Could not restore the previous empty encrypted memory" }
                else memoryVault.save(oldMemory).getOrThrow()
                val mirrorRestored = if (oldMirrorMemory.isBlank()) {
                    localMemoryPrefs.edit().remove("notes").commit()
                } else {
                    localMemoryPrefs.edit().putString("notes", oldMirrorMemory).commit()
                }
                check(mirrorRestored) { "Could not restore the local memory mirror" }
            }
            val rollbackSummary = if (rollbackFailures.isEmpty()) {
                "Previous device data was restored successfully."
            } else {
                "Rollback was incomplete: " + rollbackFailures.joinToString("; ")
            }
            throw IllegalStateException("Device recovery restore failed. $rollbackSummary", restoreFailure)
        }
        Preview(
            version = parsed.version,
            recordCount = parsed.records.size,
            appProfileCount = parsed.records.keys.count { it.startsWith("app_profile_") },
            workflowCheckpointCount = parsed.records.keys.count { it.startsWith("workflow_checkpoint_") },
            expertProjectCount = parsed.records["expert_project_library"]?.let { JSONArray(it).length() } ?: 0,
            hasMemory = parsed.memory.isNotBlank(),
            hasActiveProject = parsed.activeProject.isNotBlank(),
            hasKnowledgeGraph = decodeKnowledgeGraph(parsed.version, parsed.knowledgeGraph).let { it.allNodes().isNotEmpty() || it.allEdges().isNotEmpty() }
        )
    }

    private fun parse(raw: String): Parsed {
        require(raw.isNotBlank() && raw.length <= MAX_BUNDLE_CHARS) { "Recovery bundle is empty or too large" }
        val encoded = raw.toByteArray(Charsets.UTF_8)
        try {
            require(encoded.size <= MAX_BUNDLE_CHARS) { "Recovery bundle exceeds the UTF-8 size limit" }
        } finally {
            encoded.fill(0)
        }
        val root = JSONObject(raw)
        val versionValue = root.opt("version")
        require(versionValue is Number && versionValue.toDouble().isFinite() &&
            versionValue.toDouble() % 1.0 == 0.0) { "Recovery bundle version must be a whole number." }
        val version = versionValue.toInt()
        require(version in 1..3) { "Unsupported recovery bundle version" }
        if (root.has("createdAt") && !root.isNull("createdAt")) {
            val createdAt = root.opt("createdAt")
            val timestamp = (createdAt as? Number)?.toDouble()
            require(timestamp != null && timestamp.isFinite() && timestamp > 0.0 &&
                timestamp % 1.0 == 0.0 &&
                timestamp <= System.currentTimeMillis().toDouble() + 86_400_000.0) {
                "Recovery bundle creation timestamp is invalid or more than 24 hours in the future."
            }
        }
        val itemsValue = root.opt("items")
        require(itemsValue is JSONObject) { "Recovery bundle is missing its records" }
        val sourceItems = itemsValue
        require(sourceItems.length() <= 1000) { "Recovery bundle contains too many records" }
        val records = linkedMapOf<String, String>()
        val keys = sourceItems.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = sourceItems.get(key)
            require(value is String) { "Recovery record '$key' is not text" }
            val allowed = if (version == 1) key in legacyV1Keys else prefixes.any { key.startsWith(it) }
            require(allowed) { "Recovery bundle contains an unapproved key: $key" }
            if (version in 2..3) validateRecord(key, value)
            else if (key in setOf("person_directory", "kids_care_log", "task_inbox")) JSONArray(value)
            else if (key == "kids_profile" && value.isNotBlank()) JSONObject(value)
            if (version in 2..3) records[key] = value
            else if (key !in setOf("workflow_checkpoint", "active_project", "digital_twin")) records[key] = value
        }

        val memoryValue = root.opt("memory")
        require(memoryValue == null || memoryValue is String) { "Recovery memory section must be text" }
        val memory = memoryValue as? String ?: ""
        var project = ""
        var twin = JSONObject().put("name", "").put("language", "Hindi").put("style", "step-by-step")
        var graph = "[]"
        if (version in 2..3) {
            val expectedSchema = if (version == 3) "shraddha-device-recovery-v3" else "shraddha-device-recovery-v2"
            require(root.strictString("schema", "") == expectedSchema) { "Recovery bundle schema mismatch" }
            val preferences = root.optJSONObject("preferences") ?: error("Recovery preferences are missing")
            val projectValue = preferences.opt("activeProject")
            require(projectValue == null || projectValue is String) { "Active project backup must be text" }
            project = projectValue as? String ?: ""
            val twinValue = preferences.opt("digitalTwin")
            require(twinValue is JSONObject) { "Digital twin preferences are malformed" }
            twin = twinValue
            twin.strictString("name", "")
            twin.strictString("language", "Hindi")
            twin.strictString("style", "step-by-step")
            val graphValue = preferences.opt("knowledgeGraph")
            require(graphValue == null || graphValue is String) { "Knowledge graph backup must be text" }
            graph = graphValue as? String ?: if (version == 3) "" else "[]"
            require(graph.length <= 80_000) { "Knowledge graph is too large" }
            require(project.length <= 100_000) { "Active project is too large" }
        } else {
            val projectValue = sourceItems.opt("active_project")
            require(projectValue == null || projectValue is String) { "Legacy active project backup must be text" }
            project = projectValue as? String ?: ""
            val oldTwinValue = sourceItems.opt("digital_twin")
            require(oldTwinValue == null || oldTwinValue is String) { "Legacy digital twin backup must be text" }
            val oldTwin = oldTwinValue as? String ?: ""
            if (oldTwin.isNotBlank()) twin = JSONObject(oldTwin)
        }
        if (project.isNotBlank()) JSONObject(project)
        decodeKnowledgeGraph(version, graph)
        require(memory.length <= 16_000) { "Recovered memory exceeds the supported limit" }
        require(twin.optString("name").length <= 100 && twin.optString("language").length <= 40 && twin.optString("style").length <= 80) {
            "Digital twin preferences are invalid"
        }
        return Parsed(version, records, memory, project, twin, graph)
    }

    private fun decodeKnowledgeGraph(version: Int, raw: String): KnowledgeGraph {
        if (version >= 3) return KnowledgeGraphCodec.decode(raw)
        val legacy = JSONArray(raw)
        require(legacy.length() <= KnowledgeGraph.MAX_NODES) { "Knowledge graph contains too many notes" }
        val graph = KnowledgeGraph()
        val ids = hashSetOf<String>()
        for (index in 0 until legacy.length()) {
            val item = legacy.getJSONObject(index)
            val id = item.strictString("id", "").ifBlank { "legacy-$index" }
            val label = item.strictString("label", "")
            val kind = item.strictString("kind", "Note")
            val note = item.strictString("note", "")
            val updatedAt = (if (item.has("updatedAt") && !item.isNull("updatedAt")) {
                item.strictLong("updatedAt", 0L)
            } else {
                item.strictLong("updated", System.currentTimeMillis())
            }).takeIf { it > 0L } ?: System.currentTimeMillis()
            require(id == id.trim() && ids.add(id)) { "Legacy knowledge graph contains a duplicate or malformed note ID" }
            require(label.isNotBlank() && label.length <= 160 && kind.length <= 40 && note.length <= 1_000) {
                "Legacy knowledge graph contains an invalid note"
            }
            graph.upsert(KnowledgeNode(id, label, kind, note, updatedAt))
        }
        return graph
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
                else -> error("Unsupported preference value while restoring recovery bundle")
            }
        }
        check(editor.commit()) { "Could not restore previous recovery preferences" }
    }

    /** Validates only the explicitly user-owned people/care/task records for portable backup. */
    fun validatePortableUserRecords(records: Map<String, String>): Result<Unit> = runCatching {
        val allowed = setOf("person_directory", "kids_profile", "kids_care_log", "task_inbox")
        require(records.keys.all { it in allowed }) { "Backup contains an unapproved device user-data key." }
        records.forEach { (key, value) -> validateRecord(key, value) }
    }

    private fun validateRecord(key: String, value: String) {
        when {
            key == "person_directory" -> {
                val array = JSONArray(value)
                require(array.length() <= 50)
                val ids = mutableSetOf<String>()
                for (i in 0 until array.length()) {
                    val person = array.getJSONObject(i)
                    val id = person.getString("id")
                    require(id.matches(Regex("[A-Za-z0-9_-]{8,64}")) && ids.add(id))
                }
            }
            key == "kids_profile" -> JSONObject(value)
            key == "kids_care_log" || key == "task_inbox" -> JSONArray(value)
            key.startsWith("workflow_checkpoint_") -> {
                require(key.matches(Regex("workflow_checkpoint_[a-f0-9]{32}")))
                val checkpoint = JSONObject(value)
                val snapshot = WorkflowCheckpoint(
                    packageName = checkpoint.optString("packageName"),
                    workflowName = checkpoint.optString("workflowName"),
                    workflowHash = checkpoint.optString("workflowHash"),
                    nextStep = checkpoint.optInt("nextStep", -1),
                    totalSteps = checkpoint.optInt("totalSteps", -1),
                    state = checkpoint.optString("state"),
                    expectedText = checkpoint.optString("expectedText"),
                    beforeScreenFingerprint = checkpoint.optString("beforeScreenFingerprint"),
                    expectedTextAbsentBefore = checkpoint.optBoolean("expectedTextAbsentBefore", false),
                    updatedAt = checkpoint.optLong("updatedAt")
                )
                require(WorkflowCheckpointPolicy.isValid(snapshot)) {
                    "Workflow checkpoint contains invalid identity, progress, or recovery evidence."
                }
            }
            key.startsWith("app_profile_") -> {
                require(key.matches(Regex("app_profile_[a-f0-9]{32}")))
                val profile = AppTrainingProfile.fromJson(JSONObject(value))
                require(profile.packageName.isNotBlank())
            }
            key == "expert_project_library" -> {
                val projects = JSONArray(value)
                require(projects.length() <= 20)
                for (index in 0 until projects.length()) ExpertProjectLibrary.Entry.fromJson(projects.getJSONObject(index))
            }
            else -> error("Unsupported recovery key: $key")
        }
    }

    private fun writeProject(prefs: android.content.SharedPreferences, value: String): Boolean =
        prefs.edit().putString("active_project", value).commit()

    private fun writeTwin(prefs: android.content.SharedPreferences, twin: JSONObject): Boolean =
        prefs.edit()
            .putString("name", twin.optString("name", ""))
            .putString("language", twin.optString("language", "Hindi"))
            .putString("style", twin.optString("style", "step-by-step"))
            .commit()
}

private fun JSONObject.strictString(key: String, default: String): String {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is String) { "Recovery field '$key' must be text." }
    return value
}

private fun JSONObject.strictLong(key: String, default: Long): Long {
    if (!has(key) || isNull(key)) return default
    val value = opt(key)
    require(value is Number) { "Recovery field '$key' must be a whole number." }
    return try {
        BigDecimal(value.toString()).longValueExact()
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Recovery field '$key' must be a whole number within the supported range.")
    } catch (_: NumberFormatException) {
        throw IllegalArgumentException("Recovery field '$key' must be a whole number.")
    }
}

