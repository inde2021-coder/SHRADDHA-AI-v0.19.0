package `in`.shraddha.ai.link

import org.json.JSONObject
import java.util.UUID

/**
 * Versioned Android/Windows workflow synchronization envelope.
 *
 * The relay transports this envelope inside the existing mutually verified E2E channel.
 * It contains no pairing tokens, credentials, or raw approval secrets.
 */
data class WorkflowSyncEnvelope(
    val messageId: String,
    val runId: String,
    val workflowId: String,
    val revision: Long,
    val event: Event,
    val createdAtMillis: Long,
    val payload: JSONObject
) {
    enum class Event {
        PLAN_SNAPSHOT, STEP_STARTED, STEP_RESULT, CHECKPOINT,
        RECOVERY_REQUEST, RECOVERY_STATE
    }

    fun toJson(): JSONObject = JSONObject()
        .put("protocol", PROTOCOL)
        .put("version", VERSION)
        .put("messageId", messageId)
        .put("runId", runId)
        .put("workflowId", workflowId)
        .put("revision", revision)
        .put("event", event.name)
        .put("createdAtMillis", createdAtMillis)
        .put("payload", JSONObject(payload.toString()))

    companion object {
        const val PROTOCOL = "shraddha.workflow.sync"
        const val VERSION = 1
        const val MAX_PAYLOAD_BYTES = 64 * 1024

        fun create(
            runId: String,
            workflowId: String,
            revision: Long,
            event: Event,
            payload: JSONObject,
            nowMillis: Long = System.currentTimeMillis()
        ): WorkflowSyncEnvelope = WorkflowSyncEnvelope(
            UUID.randomUUID().toString().replace("-", ""),
            runId, workflowId, revision, event, nowMillis, JSONObject(payload.toString())
        ).also { it.validate() }

        fun parse(raw: String): WorkflowSyncEnvelope {
            require(raw.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES + 2_048) {
                "Workflow sync message exceeds the size limit."
            }
            val json = JSONObject(raw)
            require(json.optString("protocol") == PROTOCOL) { "Unknown workflow sync protocol." }
            require(json.optInt("version", -1) == VERSION) { "Unsupported workflow sync version." }
            val payload = json.optJSONObject("payload") ?: error("Workflow sync payload is missing.")
            return WorkflowSyncEnvelope(
                json.optString("messageId"),
                json.optString("runId"),
                json.optString("workflowId"),
                json.optLong("revision", -1L),
                runCatching { Event.valueOf(json.optString("event")) }
                    .getOrElse { throw IllegalArgumentException("Unknown workflow sync event.") },
                json.optLong("createdAtMillis", -1L),
                payload
            ).also { it.validate() }
        }
    }

    fun validate() {
        require(messageId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) { "Workflow sync message ID is invalid." }
        require(runId.matches(Regex("[a-f0-9]{64}"))) { "Workflow run ID is invalid." }
        require(workflowId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Workflow ID is invalid." }
        require(revision >= 0L) { "Workflow revision cannot be negative." }
        require(createdAtMillis > 0L) { "Workflow timestamp is invalid." }
        require(payload.toString().toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
            "Workflow sync payload exceeds 64 KB."
        }
    }
}
