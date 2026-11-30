package in.shraddha.ai.core.brain

import android.content.Context
import in.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject

/**
 * Encrypted Android-side pointer and last-known snapshot for a Windows-owned workflow.
 * Windows remains the source of truth; this mirror lets Android reconnect and request INSPECT.
 */
data class RemoteBrainWorkflowLink(
    val workflowId: String,
    val peerId: String,
    val status: String,
    val snapshotJson: String,
    val updatedAtEpochMs: Long
)

class EncryptedRemoteBrainWorkflowMirror(context: Context) {
    private val store = EncryptedFeatureStore(context.applicationContext)

    fun save(link: RemoteBrainWorkflowLink): Result<Unit> = runCatching {
        require(link.workflowId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(link.peerId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(link.status.length <= 40 && link.snapshotJson.length <= 24_000)
        val json = JSONObject()
            .put("schema", SCHEMA)
            .put("workflowId", link.workflowId)
            .put("peerId", link.peerId)
            .put("status", link.status)
            .put("snapshot", link.snapshotJson)
            .put("updatedAt", link.updatedAtEpochMs)
        store.put(KEY, json.toString()).getOrThrow()
    }

    fun load(): Result<RemoteBrainWorkflowLink?> = runCatching {
        val raw = store.get(KEY).getOrThrow()
        if (raw.isBlank()) return@runCatching null
        val json = JSONObject(raw)
        require(json.getInt("schema") == SCHEMA)
        RemoteBrainWorkflowLink(
            workflowId = json.getString("workflowId"),
            peerId = json.getString("peerId"),
            status = json.getString("status"),
            snapshotJson = json.optString("snapshot"),
            updatedAtEpochMs = json.getLong("updatedAt")
        ).also {
            require(it.workflowId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            require(it.peerId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            require(it.status.length <= 40 && it.snapshotJson.length <= 24_000)
        }
    }

    fun clear(): Result<Unit> = runCatching {
        check(store.remove(KEY)) { "Could not clear encrypted remote workflow mirror." }
    }

    companion object {
        private const val KEY = "remote_brain_workflow_mirror_v1"
        private const val SCHEMA = 1
    }
}
