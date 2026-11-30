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
                    val name = rawName.replace("\\", "/").substringAfterLast('/').take(120)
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

        fun load(context: Context): WorkflowProgressSnapshot? = runCatching {
            val json = JSONObject(context.getSharedPreferences("workflow_progress_v1", Context.MODE_PRIVATE)
                .getString("latest", null) ?: return null)
            WorkflowProgressSnapshot(
                json.getString("runId"), json.getString("workflowId"), json.getLong("revision"),
                json.getString("event"), json.getString("status"), json.getInt("completedSteps"),
                json.getInt("totalSteps"), json.getInt("remainingSteps"),
                json.optInt("activeStep", -1).takeIf { it in 1..30 },
                json.optInt("nextStep", -1).takeIf { it in 1..30 }, json.optBoolean("recoverable"),
                (0 until minOf(json.optJSONArray("outputNames")?.length() ?: 0, 8))
                    .mapNotNull { json.optJSONArray("outputNames")?.optString(it)?.takeIf(String::isNotBlank) },
                json.getLong("updatedAtMillis")
            )
        }.getOrNull()

        fun save(context: Context, snapshot: WorkflowProgressSnapshot): Boolean {
            val outputs = org.json.JSONArray().also { array -> snapshot.outputNames.take(8).forEach(array::put) }
            val json = JSONObject().put("runId", snapshot.runId).put("workflowId", snapshot.workflowId)
                .put("revision", snapshot.revision).put("event", snapshot.event).put("status", snapshot.status)
                .put("completedSteps", snapshot.completedSteps).put("totalSteps", snapshot.totalSteps)
                .put("remainingSteps", snapshot.remainingSteps).put("activeStep", snapshot.activeStep ?: -1)
                .put("nextStep", snapshot.nextStep ?: -1).put("recoverable", snapshot.recoverable)
                .put("outputNames", outputs).put("updatedAtMillis", snapshot.updatedAtMillis)
            return context.getSharedPreferences("workflow_progress_v1", Context.MODE_PRIVATE)
                .edit().putString("latest", json.toString()).commit()
        }
    }
}