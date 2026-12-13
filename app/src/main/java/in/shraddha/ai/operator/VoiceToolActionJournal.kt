package `in`.shraddha.ai.operator

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject

/**
 * Write-ahead journal for voice-triggered device actions which do not pass through
 * the typed Operator bridge (calls, messaging, downloads and file-manager handoffs).
 * Arguments and message bodies are deliberately never persisted.
 */
internal object VoiceToolActionResultPolicy {
    private val readOnlyTools = setOf(
        "get_akkps_runner_inventory",
        "list_paired_devices",
        "hardware_status",
        "read_screen",
        "list_app_workflows",
        "web_search",
        "file_list",
        "file_read",
        "file_search"
    )
    private val readOnlyActions = setOf(
        "phone_status",
        "screen_read",
        "screen_read_with_local_ocr",
        "hardware_status"
    )

    fun journalState(status: String, tool: String = "", action: String = ""): String =
        when (status.lowercase(java.util.Locale.ROOT)) {
            "needs_user_action", "confirmation_required", "needs_clarification", "unsupported", "blocked", "draft" -> "RESULT_RECORDED"
            "success" -> if (
                tool.lowercase(java.util.Locale.ROOT) in readOnlyTools ||
                action.lowercase(java.util.Locale.ROOT) in readOnlyActions
            ) "RESULT_RECORDED" else "UNCERTAIN"
            else -> "UNCERTAIN"
        }

    fun requiresManualVerification(status: String, tool: String, action: String): Boolean =
        status.equals("success", ignoreCase = true) &&
            journalState(status, tool, action) == "UNCERTAIN"

    fun normalizeStoredState(storedState: String, resultStatus: String): String =
        if (
            storedState == "RESULT_RECORDED" &&
            resultStatus.lowercase(java.util.Locale.ROOT) in setOf("queued", "error", "failed", "verification_pending")
        ) "UNCERTAIN" else storedState
}

class VoiceToolActionJournal(context: Context) {
    private val appContext = context.applicationContext
    private val store = EncryptedFeatureStore(appContext)
    private val key = "voice_tool_action_journal_latest"

    data class Entry(
        val taskId: String,
        val tool: String,
        val state: String,
        val action: String,
        val resultStatus: String,
        val updatedAt: Long
    )

    @Synchronized
    fun begin(taskId: String, tool: String): Boolean {
        if (!taskId.matches(Regex("voice_[A-Fa-f0-9]{32}"))) return false
        if (!tool.matches(Regex("[a-zA-Z0-9_]{1,80}"))) return false
        // Never overwrite an unresolved action from a previous process/session.
        val previous = readResult().getOrElse { return false }
        if (previous?.state in setOf("EXECUTING", "FAILED", "UNCERTAIN")) return false
        val payload = JSONObject()
            .put("task_id", taskId)
            .put("tool", tool)
            .put("state", "EXECUTING")
            .put("action", "")
            .put("result_status", "")
            .put("updated_at", System.currentTimeMillis())
        return store.put(key, payload.toString()).isSuccess
    }

    @Synchronized
    fun finish(taskId: String, result: JSONObject): Boolean {
        val current = readResult().getOrNull() ?: return false
        if (current.taskId != taskId || current.state != "EXECUTING") return false
        val status = result.optString("status", "unknown").take(40)
        val action = result.optString("action", "").take(80)
        val completed = JSONObject()
            .put("task_id", current.taskId)
            .put("tool", current.tool)
            .put("state", VoiceToolActionResultPolicy.journalState(status, current.tool, action))
            .put("action", action)
            .put("result_status", status)
            .put("updated_at", System.currentTimeMillis())
        return store.put(key, completed.toString()).isSuccess
    }

    /** Explicit user attestation after inspecting the target app; this never replays the action. */
    @Synchronized
    fun markManuallyVerified(taskId: String): Boolean {
        val current = readResult().getOrNull() ?: return false
        if (current.taskId != taskId || current.state !in setOf("EXECUTING", "FAILED", "UNCERTAIN")) return false
        val commandStep = CommandExecutionJournal(appContext).reconcileForCapability(
            capability = "voice_tool",
            stepId = "voice-action",
            verifiedState = CommandStepState.SUCCEEDED,
            evidenceCode = "user_checked_target_app"
        ) ?: return false
        if (commandStep.state != CommandStepState.SUCCEEDED) return false
        val verified = JSONObject()
            .put("task_id", current.taskId)
            .put("tool", current.tool)
            .put("state", "MANUALLY_VERIFIED")
            .put("action", current.action)
            .put("result_status", "user_checked_target_app")
            .put("updated_at", System.currentTimeMillis())
        return store.put(key, verified.toString()).isSuccess
    }

    /** User confirms the side effect did not happen; mark blocked so an explicit retry is safe. */
    @Synchronized
    fun markManuallyNotExecuted(taskId: String): Boolean {
        val current = readResult().getOrNull() ?: return false
        if (current.taskId != taskId || current.state !in setOf("EXECUTING", "FAILED", "UNCERTAIN")) return false
        val commandStep = CommandExecutionJournal(appContext).reconcileForCapability(
            capability = "voice_tool",
            stepId = "voice-action",
            verifiedState = CommandStepState.BLOCKED,
            evidenceCode = "user_confirmed_not_executed"
        ) ?: return false
        if (commandStep.state != CommandStepState.BLOCKED) return false
        val notExecuted = JSONObject()
            .put("task_id", current.taskId)
            .put("tool", current.tool)
            .put("state", "MANUALLY_NOT_EXECUTED")
            .put("action", current.action)
            .put("result_status", "user_confirmed_not_executed")
            .put("updated_at", System.currentTimeMillis())
        return store.put(key, notExecuted.toString()).isSuccess
    }

    @Synchronized
    fun latest(): Entry? = readResult().getOrNull()

    @Synchronized
    fun latestResult(): Result<Entry?> = readResult()

    private fun readResult(): Result<Entry?> = runCatching {
        val raw = store.get(key).getOrThrow().orEmpty()
        if (raw.isBlank()) return@runCatching null
        val json = JSONObject(raw)
        val taskId = json.getString("task_id")
        val tool = json.getString("tool")
        val storedState = json.getString("state")
        val action = json.optString("action")
        val resultStatus = json.optString("result_status")
        // Migrate older builds where queued/ambiguous results were stored as a completed
        // record even though the command journal correctly kept the external action uncertain.
        val state = VoiceToolActionResultPolicy.normalizeStoredState(storedState, resultStatus)
        require(taskId.matches(Regex("voice_[A-Fa-f0-9]{32}"))) { "Stored voice action journal task ID is invalid." }
        require(tool.matches(Regex("[a-zA-Z0-9_]{1,80}"))) { "Stored voice action journal tool is invalid." }
        require(state in setOf("EXECUTING", "RESULT_RECORDED", "FAILED", "UNCERTAIN", "MANUALLY_VERIFIED", "MANUALLY_NOT_EXECUTED")) {
            "Stored voice action journal state is invalid."
        }
        Entry(
            taskId = taskId,
            tool = tool,
            state = state,
            action = action,
            resultStatus = resultStatus,
            updatedAt = json.optLong("updated_at")
        )
    }
}
