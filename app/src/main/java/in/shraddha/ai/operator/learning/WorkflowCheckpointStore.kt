package `in`.shraddha.ai.operator.learning

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.security.MessageDigest

/** Encrypted, device-local checkpoints. Only verified step boundaries are resumable. */
data class WorkflowCheckpoint(
    val packageName: String,
    val workflowName: String,
    val workflowHash: String,
    val nextStep: Int,
    val totalSteps: Int,
    val state: String,
    val expectedText: String = "",
    val beforeScreenFingerprint: String = "",
    val expectedTextAbsentBefore: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

class WorkflowCheckpointStore(context: Context) {
    private val encrypted = EncryptedFeatureStore(context.applicationContext)

    fun fingerprint(steps: List<LearnedStep>): String {
        val canonical = steps.joinToString("|") {
            val fields = listOf(it.id, it.action, it.targetRole, it.targetLabel, it.inputTemplate, it.expectedText, it.destructive)
            // Legacy workflows default to DOWN. Keep their historical fingerprint
            // unchanged so an existing verified checkpoint remains resumable.
            val withScroll = if (it.scrollDirection.equals("DOWN", true)) fields else fields + it.scrollDirection.uppercase()
            val canonicalFields = if (it.action.equals("SWIPE", true)) withScroll + it.swipeDirection.uppercase() else withScroll
            canonicalFields.joinToString("¦")
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun get(packageName: String, workflowName: String): WorkflowCheckpoint? =
        getResult(packageName, workflowName).getOrNull()

    fun getResult(packageName: String, workflowName: String): Result<WorkflowCheckpoint?> = runCatching {
        require(WorkflowCheckpointPolicy.isValidIdentity(packageName, workflowName)) {
            "Workflow checkpoint identity is invalid."
        }
        val raw = encrypted.get(key(packageName, workflowName)).getOrThrow()
        if (raw.isBlank()) return@runCatching null
        val o = JSONObject(raw)
        val checkpoint = WorkflowCheckpoint(
            packageName = o.getString("packageName"),
            workflowName = o.getString("workflowName"),
            workflowHash = o.getString("workflowHash"),
            nextStep = o.getInt("nextStep"),
            totalSteps = o.getInt("totalSteps"),
            state = o.getString("state"),
            expectedText = o.optString("expectedText"),
            beforeScreenFingerprint = o.optString("beforeScreenFingerprint"),
            expectedTextAbsentBefore = o.optBoolean("expectedTextAbsentBefore", false),
            updatedAt = o.optLong("updatedAt")
        )
        require(checkpoint.packageName == packageName && checkpoint.workflowName == workflowName) {
            "Workflow checkpoint identity mismatch; saved data was preserved."
        }
        require(WorkflowCheckpointPolicy.isValid(checkpoint)) {
            "Workflow checkpoint fields are invalid; saved data was preserved."
        }
        checkpoint
    }

    fun save(checkpoint: WorkflowCheckpoint): Boolean {
        if (!WorkflowCheckpointPolicy.isValid(checkpoint)) return false
        val json = JSONObject()
            .put("packageName", checkpoint.packageName)
            .put("workflowName", checkpoint.workflowName)
            .put("workflowHash", checkpoint.workflowHash)
            .put("nextStep", checkpoint.nextStep)
            .put("totalSteps", checkpoint.totalSteps)
            .put("state", checkpoint.state)
            .put("expectedText", checkpoint.expectedText.take(300))
            .put("beforeScreenFingerprint", checkpoint.beforeScreenFingerprint.take(128))
            .put("expectedTextAbsentBefore", checkpoint.expectedTextAbsentBefore)
            .put("updatedAt", checkpoint.updatedAt)
        return encrypted.put(key(checkpoint.packageName, checkpoint.workflowName), json.toString()).isSuccess
    }

    /** Exports verified checkpoints; in-flight steps are marked failed in the portable copy. */
    @Synchronized
    fun exportForBackup(): Result<Map<String, String>> = runCatching {
        val records = encrypted.getAllWithPrefixes(setOf("workflow_checkpoint_")).getOrThrow()
        validateBackupRecords(records).getOrThrow()
        records.mapValues { (_, raw) -> safeBackupCheckpoint(raw) }
    }

    @Synchronized
    fun validateBackupRecords(records: Map<String, String>): Result<Unit> = runCatching {
        require(records.size <= 200) { "Backup contains too many app workflow checkpoints." }
        records.forEach { (recordKey, raw) ->
            require(recordKey.matches(Regex("workflow_checkpoint_[a-f0-9]{32}"))) {
                "Backup contains an invalid workflow checkpoint key."
            }
            require(raw.isNotBlank() && raw.length <= 20_000) { "Workflow checkpoint is empty or too large." }
            val checkpoint = decodeCheckpoint(raw)
            require(recordKey == key(checkpoint.packageName, checkpoint.workflowName)) {
                "Workflow checkpoint key does not match its app and workflow identity."
            }
            require(WorkflowCheckpointPolicy.isValid(checkpoint)) {
                "Backup contains an invalid workflow checkpoint."
            }
        }
    }

    /** Replaces only app-workflow checkpoints and makes any interrupted step non-resumable. */
    @Synchronized
    fun restoreFromBackup(records: Map<String, String>): Result<Unit> = runCatching {
        validateBackupRecords(records).getOrThrow()
        val safeRecords = records.mapValues { (_, raw) -> safeBackupCheckpoint(raw) }
        val oldKeys = encrypted.getAllWithPrefixes(setOf("workflow_checkpoint_")).getOrThrow().keys
        encrypted.putAllAndRemove(safeRecords, oldKeys - safeRecords.keys).getOrThrow()
    }

    private fun decodeCheckpoint(raw: String): WorkflowCheckpoint {
        val o = JSONObject(raw)
        return WorkflowCheckpoint(
            packageName = o.getString("packageName"),
            workflowName = o.getString("workflowName"),
            workflowHash = o.getString("workflowHash"),
            nextStep = o.getInt("nextStep"),
            totalSteps = o.getInt("totalSteps"),
            state = o.getString("state"),
            expectedText = o.optString("expectedText"),
            beforeScreenFingerprint = o.optString("beforeScreenFingerprint"),
            expectedTextAbsentBefore = o.optBoolean("expectedTextAbsentBefore", false),
            updatedAt = o.optLong("updatedAt")
        )
    }

    private fun safeBackupCheckpoint(raw: String): String {
        val checkpoint = decodeCheckpoint(raw)
        val safe = if (checkpoint.state == "EXECUTING") checkpoint.copy(
            state = "FAILED",
            expectedText = "",
            beforeScreenFingerprint = "",
            expectedTextAbsentBefore = false,
            updatedAt = System.currentTimeMillis()
        ) else checkpoint
        return JSONObject()
            .put("packageName", safe.packageName)
            .put("workflowName", safe.workflowName)
            .put("workflowHash", safe.workflowHash)
            .put("nextStep", safe.nextStep)
            .put("totalSteps", safe.totalSteps)
            .put("state", safe.state)
            .put("expectedText", safe.expectedText)
            .put("beforeScreenFingerprint", safe.beforeScreenFingerprint)
            .put("expectedTextAbsentBefore", safe.expectedTextAbsentBefore)
            .put("updatedAt", safe.updatedAt)
            .toString()
    }

    fun clear(packageName: String, workflowName: String): Boolean {
        if (!WorkflowCheckpointPolicy.isValidIdentity(packageName, workflowName)) return false
        return encrypted.remove(key(packageName, workflowName))
    }

    private fun key(packageName: String, workflowName: String): String {
        val raw = "$packageName|$workflowName".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
            .take(16).joinToString("") { "%02x".format(it) }
        return "workflow_checkpoint_$digest"
    }
}


/** Deterministic, side-effect-free decision for reconciling a process-death checkpoint. */
internal object InterruptedStepRecovery {
    enum class Decision { VERIFIED_COMPLETE, AMBIGUOUS }

    fun assess(expectedText: String, visibleText: Collection<String>, beforeScreenFingerprint: String, currentScreenFingerprint: String, expectedTextAbsentBefore: Boolean): Decision {
        val expected = expectedText.trim()
        val unsafeControl = { value: String -> value.any { ch ->
            val type = Character.getType(ch.code)
            type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
        } }
        if (unsafeControl(expected)) return Decision.AMBIGUOUS
        val validFingerprint = Regex("[a-fA-F0-9]{64}")
        if (expected.isBlank() ||
            !validFingerprint.matches(beforeScreenFingerprint) ||
            !validFingerprint.matches(currentScreenFingerprint) ||
            beforeScreenFingerprint.equals(currentScreenFingerprint, ignoreCase = true) ||
            !expectedTextAbsentBefore) return Decision.AMBIGUOUS
        // Normalize whitespace and require phrase boundaries. A short expected label such
        // as "OK" must not be accepted merely because it appears inside "TOKEN".
        val normalizedExpected = expected.replace(Regex("\\s+"), " ")
        val phrasePattern = Regex(
            "(?<![\\p{L}\\p{N}])" + Regex.escape(normalizedExpected) + "(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE
        )
        val matched = visibleText.asSequence()
            .filter { it.isNotBlank() && it.length <= 2_000 && !unsafeControl(it) }
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .any { visible -> phrasePattern.containsMatchIn(visible) }
        return if (matched) Decision.VERIFIED_COMPLETE else Decision.AMBIGUOUS
    }
}


/** Deterministic stop handling; an in-flight side effect must be verified before pausing. */
internal object WorkflowStopPolicy {
    enum class Decision { SAVE_PAUSED, WAIT_FOR_VERIFICATION, KEEP_EXISTING, NO_CHECKPOINT }

    fun decide(state: String?): Decision = when (state) {
        "READY" -> Decision.SAVE_PAUSED
        "EXECUTING" -> Decision.WAIT_FOR_VERIFICATION
        null -> Decision.NO_CHECKPOINT
        else -> Decision.KEEP_EXISTING
    }
}

/** Shared validation for encrypted checkpoint reads and writes. */
internal object WorkflowCheckpointPolicy {
    private fun hasUnsafeControl(value: String): Boolean = value.any {
        val type = Character.getType(it.code)
        type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private val allowedStates = setOf("READY", "PAUSED", "WAITING_CONFIRMATION", "WAITING_AUTHENTICATION", "EXECUTING", "FAILED")

    fun isValidIdentity(packageName: String, workflowName: String): Boolean {
        val validPackage = packageName.length in 3..255 &&
            packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) &&
            packageName.split('.').all { it.length <= 63 }
        val validWorkflowName = workflowName.isNotBlank() &&
            workflowName == workflowName.trim() &&
            workflowName.length <= 120 &&
            !hasUnsafeControl(workflowName)
        return validPackage && validWorkflowName
    }

    fun isValid(checkpoint: WorkflowCheckpoint): Boolean {
        val validIdentity = isValidIdentity(checkpoint.packageName, checkpoint.workflowName)
        val validEvidence = checkpoint.expectedText.length <= 300 &&
            !hasUnsafeControl(checkpoint.expectedText) &&
            (checkpoint.beforeScreenFingerprint.isEmpty() ||
                checkpoint.beforeScreenFingerprint.matches(Regex("[a-fA-F0-9]{64}"))) &&
            (!checkpoint.expectedTextAbsentBefore ||
                (checkpoint.expectedText.isNotBlank() && checkpoint.beforeScreenFingerprint.isNotBlank()))
        return validIdentity &&
            checkpoint.workflowHash.matches(Regex("[a-fA-F0-9]{64}")) &&
            checkpoint.totalSteps in 1..100 &&
            checkpoint.nextStep in 0..checkpoint.totalSteps &&
            checkpoint.state in allowedStates &&
            validEvidence &&
            checkpoint.updatedAt > 0L
    }
}
