package `in`.shraddha.ai.future

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.util.Locale

/**
 * Durable, device-local evidence for each background council stage.
 *
 * Provider outputs can contain user data, so records are written only to the existing
 * Android-Keystore-backed encrypted feature store. WorkManager Data contains only task IDs
 * and short status strings; it never carries raw prompts, provider outputs or API keys.
 */
class CouncilEvidenceStore @JvmOverloads constructor(
    context: Context,
    private val store: EncryptedFeatureStore = EncryptedFeatureStore(context.applicationContext)
) {

    private fun taskToken(taskId: String): String {
        require(taskId.matches(Regex("[A-Za-z0-9_-]{1,48}"))) {
            "Council task ID must contain only 1-48 letters, digits, underscores or hyphens."
        }
        return taskId
    }

    private fun prefix(taskId: String): String = "council_" + taskToken(taskId) + "_"

    private fun isSafeEvidenceText(value: String, maxLength: Int): Boolean =
        value.length <= maxLength && value.none { character ->
            val type = Character.getType(character.code)
            (type == Character.CONTROL.toInt() &&
                character !in charArrayOf('\n', '\r', '\t')) ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
        }

    @Synchronized
    fun saveStage(
        taskId: String,
        goal: String,
        role: String,
        provider: String,
        output: String,
        attempt: Int = 0,
        completedAt: Long = System.currentTimeMillis(),
        inputFingerprint: String? = null
    ): Result<Unit> = runCatching {
        require(attempt in 0..99) { "Council attempt is out of range." }
        require(completedAt > 0L) { "Council stage completion timestamp is invalid." }
        val safeGoal = AgentCouncilInputPolicy.normalizeGoal(goal)
        require(role in setOf("Planner", "Researcher", "Specialist 1", "Specialist 2", "Specialist 3", "Specialist 4", "Specialist 5", "Critic", "Verifier")) {
            "Council stage role is not part of the supported execution plan."
        }
        val normalizedProvider = provider.uppercase(Locale.ROOT)
        require(normalizedProvider in AgentProviderPolicy.supportedProviders) {
            "Council stage provider is not supported."
        }
        val roleToken = role.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").take(12)
        require(roleToken.isNotBlank()) { "Council role is missing." }
        require(AgentCouncilInputPolicy.isSafeStageOutput(output)) {
            "Council stage output is empty, oversized or contains hidden controls."
        }
        require(inputFingerprint == null || inputFingerprint.matches(Regex("(?i)[a-f0-9]{64}"))) {
            "Council stage input fingerprint is invalid."
        }
        val record = JSONObject()
            .put("schemaVersion", 1)
            .put("taskId", taskToken(taskId))
            .put("goal", safeGoal)
            .put("role", role.take(40))
            .put("provider", normalizedProvider)
            .put("output", output)
            .put("status", "COMPLETED")
        if (inputFingerprint != null) record.put("inputFingerprint", inputFingerprint.lowercase(Locale.ROOT))
        record.put("completedAt", completedAt)
        store.put(prefix(taskId) + roleToken + "_a" + attempt, record.put("attempt", attempt).toString()).getOrThrow()
    }

    @Synchronized
    fun saveStatus(
        taskId: String,
        status: String,
        message: String,
        finalAnswer: String? = null,
        attempt: Int = 0,
        providerUsage: String? = null,
        elapsedMs: Long? = null,
        updatedAt: Long = System.currentTimeMillis()
    ): Result<Unit> = runCatching {
        require(attempt in 0..99) { "Council attempt is out of range." }
        require(isSafeEvidenceText(message, 1_000)) {
            "Council status message is oversized or contains hidden controls."
        }
        require(finalAnswer == null || finalAnswer.isBlank() ||
            AgentCouncilInputPolicy.isSafeStageOutput(finalAnswer, MAX_FINAL_ANSWER_CHARS)) {
            "Council final answer is oversized or contains hidden controls."
        }
        require(providerUsage == null || isSafeEvidenceText(providerUsage, MAX_PROVIDER_USAGE_CHARS)) {
            "Council provider usage is oversized or contains hidden controls."
        }
        require(updatedAt > 0L && (elapsedMs == null || elapsedMs >= 0L)) {
            "Council status timing metadata is invalid."
        }
        val allowed = setOf("QUEUED", "RUNNING", "RETRY_PENDING", "COMPLETED", "NEEDS_REVIEW", "FAILED", "CANCELLED")
        require(status in allowed) { "Unsupported council task status." }
        val statusKey = prefix(taskId) + "status"
        // Do not turn an encrypted-store/Keystore read failure into an empty status:
        // doing so could overwrite previously persisted token usage or a final answer.
        val previousRaw = store.get(statusKey).getOrThrow()
        val previous = previousRaw
            .takeIf { it.isNotBlank() }
            ?.also { validateBackupRecord(statusKey, it) }
            ?.let { JSONObject(it) }
        val record = JSONObject()
            .put("schemaVersion", 1)
            .put("taskId", taskToken(taskId))
            .put("status", status)
.put("message", message)
            .put("attempt", attempt)
            .put("updatedAt", updatedAt)
        val answer = finalAnswer ?: previous?.optString("finalAnswer")?.takeIf { it.isNotBlank() }
        val usage = providerUsage ?: previous?.optString("providerUsage")?.takeIf { it.isNotBlank() }
        val duration = elapsedMs ?: previous?.optLong("elapsedMs")?.takeIf { it > 0L }
        if (answer != null) record.put("finalAnswer", answer)
        if (usage != null) record.put("providerUsage", usage)
        if (duration != null) record.put("elapsedMs", duration.coerceAtLeast(0L))
        store.put(statusKey, record.toString()).getOrThrow()
    }

    @Synchronized
    fun readTask(taskId: String): Result<List<JSONObject>> = runCatching {
        store.getAllWithPrefixes(setOf(prefix(taskId))).getOrThrow()
            .toSortedMap()
            .map { (key, raw) ->
                validateBackupRecord(key, raw)
                JSONObject(raw)
            }
            .map { it }
    }

    /** Exports encrypted local council evidence for a user-protected backup. */
    fun exportForBackup(): Result<Map<String, String>> = runCatching {
        store.getAllWithPrefixes(setOf("council_")).getOrThrow().also { records ->
            require(records.size <= 1_000) { "Council evidence exceeds the backup record limit." }
            require(records.entries.sumOf { it.key.length.toLong() + it.value.length.toLong() } <= MAX_BACKUP_CHARS) {
                "Council evidence exceeds the total backup size limit."
            }
            records.forEach { (key, value) -> validateBackupRecord(key, value) }
        }
    }

    fun validateBackupRecords(records: Map<String, String>): Result<Unit> = runCatching {
        require(records.size <= 1_000) { "Backup contains too many council evidence records." }
        require(records.entries.sumOf { it.key.length.toLong() + it.value.length.toLong() } <= MAX_BACKUP_CHARS) {
            "Council evidence backup exceeds the total size limit."
        }
        records.forEach { (key, value) -> validateBackupRecord(key, value) }
    }

    /** Replaces only council evidence records. No queued action is executed by restoring evidence. */
    @Synchronized
    fun restoreFromBackup(records: Map<String, String>): Result<Unit> = runCatching {
        validateBackupRecords(records).getOrThrow()
        val safeRecords = records.mapValues { (key, value) ->
            validateBackupRecord(key, value)
            if (key.endsWith("_status")) {
                val status = JSONObject(value)
                if (status.optString("status") in setOf("QUEUED", "RUNNING", "RETRY_PENDING")) {
                    status.put("status", "FAILED")
                        .put("message", "Restored from backup. The original task was not resumed or replayed; review and submit it again if needed.")
                        .put("updatedAt", System.currentTimeMillis())
                }
                status.toString()
            } else value
        }
        val old = store.getAllWithPrefixes(setOf("council_")).getOrThrow()
        store.putAllAndRemove(safeRecords, old.keys - safeRecords.keys).getOrThrow()
    }

    private fun validateBackupRecord(key: String, raw: String) {
        require(key.matches(Regex("council_[A-Za-z0-9_-]{1,48}_(status|[a-z0-9_-]{1,12}_a[0-9]{1,2})"))) {
            "Backup contains an invalid council evidence key."
        }
        require(raw.isNotBlank() && raw.length <= 100_000)
        val record = JSONObject(raw)
        require(record.optInt("schemaVersion") == 1)
        val recordTaskId = record.optString("taskId")
        require(recordTaskId.matches(Regex("[A-Za-z0-9_-]{1,48}")) &&
            key.startsWith("council_${recordTaskId}_")) {
            "Council evidence key does not match its recorded task ID."
        }
        require(record.optInt("attempt", -1) in 0..99) { "Council evidence attempt is invalid." }
        if (key.endsWith("_status")) {
            require(record.optString("status") in setOf("QUEUED", "RUNNING", "RETRY_PENDING", "COMPLETED", "NEEDS_REVIEW", "FAILED", "CANCELLED"))
            require(isSafeEvidenceText(record.optString("message"), 1_000) && record.optLong("updatedAt") > 0L)
            require(record.optString("finalAnswer").let { it.isBlank() || AgentCouncilInputPolicy.isSafeStageOutput(it, MAX_FINAL_ANSWER_CHARS) })
            require(isSafeEvidenceText(record.optString("providerUsage"), MAX_PROVIDER_USAGE_CHARS))
            require(!record.has("elapsedMs") || record.optLong("elapsedMs", -1L) >= 0L)
        } else {
            val role = record.optString("role")
            val provider = record.optString("provider").uppercase(Locale.ROOT)
            val roleToken = role.lowercase().replace(Regex("[^a-z0-9_-]"), "_").take(12)
            require(role in setOf("Planner", "Researcher", "Specialist 1", "Specialist 2", "Specialist 3", "Specialist 4", "Specialist 5", "Critic", "Verifier"))
            require(provider in AgentProviderPolicy.supportedProviders)
            require(key == prefix(recordTaskId) + roleToken + "_a" + record.optInt("attempt", -1)) {
                "Council stage key does not match its role and attempt."
            }
            AgentCouncilInputPolicy.normalizeGoal(record.optString("goal"))
            require(record.optLong("completedAt") > 0L)
            require(record.optString("status") == "COMPLETED")
            require(AgentCouncilInputPolicy.isSafeStageOutput(record.optString("output")))
            if (record.has("inputFingerprint")) {
                require(record.optString("inputFingerprint").matches(Regex("(?i)[a-f0-9]{64}"))) {
                    "Council stage fingerprint is malformed."
                }
            }
        }
    }

    @Synchronized
    fun removeTask(taskId: String): Boolean = store.removeAllWithPrefix(prefix(taskId))

    private companion object {
        const val MAX_FINAL_ANSWER_CHARS = 9_000
        // Enough for all nine bounded provider responses plus JSON metadata.
        const val MAX_PROVIDER_USAGE_CHARS = 6_000
        const val MAX_BACKUP_CHARS = 20L * 1024L * 1024L
    }
}
