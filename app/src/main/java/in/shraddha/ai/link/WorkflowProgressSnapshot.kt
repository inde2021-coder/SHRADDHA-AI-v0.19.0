package `in`.shraddha.ai.link

import android.content.Context
import org.json.JSONObject

/** Content-free progress state shown by the Android companion screen. */
data class WorkflowProgressSnapshot(
    val runId: String, val workflowId: String, val revision: Long, val event: String,
    val status: String, val completedSteps: Int, val totalSteps: Int, val remainingSteps: Int,
    val activeStep: Int?, val nextStep: Int?, val recoverable: Boolean,
    val outputNames: List<String>, val updatedAtMillis: Long
) {
    fun toJson(): JSONObject {
        require(runId.matches(Regex("[a-f0-9]{64}")))
        require(workflowId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(revision >= 0L && updatedAtMillis > 0L)
        require(event in setOf("PLAN_SNAPSHOT", "STEP_STARTED", "STEP_RESULT", "CHECKPOINT", "RECOVERY_REQUEST", "RECOVERY_STATE"))
        require(status in setOf("queued", "running", "completed", "interrupted", "cancelled", "unavailable", "needs_review", "failed"))
        require(totalSteps in 0..30 && completedSteps in 0..totalSteps && remainingSteps in 0..30)
        val outputs = org.json.JSONArray().also { array ->
            outputNames.take(8).forEach { raw ->
                val name = raw.replace("\\", "/").substringAfterLast('/')
                    .filterNot { it.isISOControl() }.take(120)
                if (name.isNotBlank()) array.put(name)
            }
        }
        return JSONObject().put("runId", runId).put("workflowId", workflowId)
            .put("revision", revision).put("event", event).put("status", status)
            .put("completedSteps", completedSteps).put("totalSteps", totalSteps)
            .put("remainingSteps", remainingSteps).put("activeStep", activeStep ?: -1)
            .put("nextStep", nextStep ?: -1).put("recoverable", recoverable)
            .put("outputNames", outputs).put("updatedAtMillis", updatedAtMillis)
    }

    val percent: Int
        get() = if (totalSteps <= 0) 0 else ((completedSteps * 100f) / totalSteps).toInt().coerceIn(0, 100)

    /** Ignore delayed checkpoints from an older run while allowing same-run revision advances. */
    fun supersedes(current: WorkflowProgressSnapshot?): Boolean =
        current == null ||
            (runId == current.runId && revision > current.revision) ||
            (runId != current.runId && event == "PLAN_SNAPSHOT" && revision == 0L &&
                updatedAtMillis > current.updatedAtMillis)

    companion object {
        private val allowedStatuses = setOf("queued", "running", "completed", "interrupted", "cancelled", "unavailable", "needs_review", "failed")

        fun fromEnvelope(envelope: WorkflowSyncEnvelope): WorkflowProgressSnapshot {
            val payload = envelope.payload
            val total = payload.optInt("total_steps", payload.optInt("totalSteps", 0)).coerceIn(0, 30)
            val completed = payload.optInt("completed_steps", payload.optInt("completedSteps", 0)).coerceIn(0, total)
            val remaining = payload.optInt("remaining_steps", payload.optInt("remainingSteps", total - completed)).coerceIn(0, 30)
            val rawStatus = payload.optString("status", when (envelope.event) {
                WorkflowSyncEnvelope.Event.PLAN_SNAPSHOT -> "queued"
                WorkflowSyncEnvelope.Event.STEP_STARTED -> "running"
                WorkflowSyncEnvelope.Event.STEP_RESULT, WorkflowSyncEnvelope.Event.CHECKPOINT -> "running"
                WorkflowSyncEnvelope.Event.RECOVERY_REQUEST -> "interrupted"
                WorkflowSyncEnvelope.Event.RECOVERY_STATE -> "running"
            })
            val outputs = payload.optJSONArray("outputs")
            val names = buildList {
                if (outputs != null) for (i in 0 until minOf(outputs.length(), 8)) {
                    val item = outputs.optJSONObject(i) ?: continue
                    val rawName = item.optString("file_name", item.optString("fileName"))
                    val name = rawName.replace("\\", "/").substringAfterLast('/').filterNot { it.isISOControl() }.take(120)
                    if (name.isNotBlank()) add(name)
                }
            }
            return WorkflowProgressSnapshot(
                envelope.runId, envelope.workflowId, envelope.revision, envelope.event.name,
                rawStatus.takeIf { it in allowedStatuses } ?: "needs_review",
                completed, total, remaining,
                payload.optInt("active_step", payload.optInt("activeStep", -1)).takeIf { it in 1..30 },
                payload.optInt("next_step", payload.optInt("nextStep", -1)).takeIf { it in 1..30 },
                payload.optBoolean("recoverable", rawStatus == "interrupted"), names, envelope.createdAtMillis
            )
        }

        fun fromJson(json: JSONObject): WorkflowProgressSnapshot {
            val runId = json.getString("runId")
            val workflowId = json.getString("workflowId")
            val revision = json.getLong("revision")
            val event = json.getString("event")
            val status = json.getString("status")
            val total = json.getInt("totalSteps")
            val completed = json.getInt("completedSteps")
            val remaining = json.getInt("remainingSteps")
            val updatedAt = json.getLong("updatedAtMillis")
            require(runId.matches(Regex("[a-f0-9]{64}"))) { "Invalid saved workflow run ID." }
            require(workflowId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid saved workflow ID." }
            require(revision >= 0L && updatedAt > 0L) { "Invalid saved workflow revision or timestamp." }
            require(event in setOf("PLAN_SNAPSHOT", "STEP_STARTED", "STEP_RESULT", "CHECKPOINT", "RECOVERY_REQUEST", "RECOVERY_STATE")) {
                "Invalid saved workflow event."
            }
            require(status in allowedStatuses) { "Invalid saved workflow status." }
            require(total in 0..30 && completed in 0..total && remaining in 0..30) {
                "Invalid saved workflow counters."
            }
            val outputArray = json.optJSONArray("outputNames")
            val names = buildList {
                if (outputArray != null) for (index in 0 until minOf(outputArray.length(), 8)) {
                    val raw = outputArray.optString(index).replace("\\", "/")
                    val name = raw.substringAfterLast('/').filterNot { it.isISOControl() }.take(120)
                    if (name.isNotBlank()) add(name)
                }
            }
            return WorkflowProgressSnapshot(
                runId, workflowId, revision, event, status, completed, total, remaining,
                json.optInt("activeStep", -1).takeIf { it in 1..30 },
                json.optInt("nextStep", -1).takeIf { it in 1..30 },
                json.optBoolean("recoverable"), names, updatedAt
            )
        }

        fun load(context: Context): WorkflowProgressSnapshot? = runCatching {
            val raw = context.getSharedPreferences("workflow_progress_v1", Context.MODE_PRIVATE)
                .getString("latest", null) ?: return null
            fromJson(JSONObject(raw))
        }.getOrNull()

        fun save(context: Context, snapshot: WorkflowProgressSnapshot): Boolean = runCatching {
            val json = snapshot.toJson()
            context.getSharedPreferences("workflow_progress_v1", Context.MODE_PRIVATE)
                .edit().putString("latest", json.toString()).commit()
        }.getOrDefault(false)

    }
}