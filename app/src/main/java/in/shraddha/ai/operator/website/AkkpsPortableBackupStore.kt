package `in`.shraddha.ai.operator.website

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject

/**
 * Portable user-data adapter for locally saved AKKPS plot boundaries, unfinished GPS drafts,
 * and the observed runner module inventory. Authentication/session material is never included.
 */
class AkkpsPortableBackupStore(context: Context) {
    private val appContext = context.applicationContext
    private val encrypted = EncryptedFeatureStore(appContext)
    private val prefixes = setOf("akkps_boundary_", "akkps_runner_observed_module_inventory_v1", "akkps_runner_module_inventory_v1")
    private val boundaryKey = Regex("akkps_boundary_[a-f0-9]{32}")
    private val draftKey = Regex("akkps_boundary_draft_[a-f0-9]{32}")

    fun exportForBackup(): Result<JSONObject> = runCatching {
        val records = encrypted.getAllWithPrefixes(prefixes).getOrThrow()
        JSONObject()
            .put("version", 2)
            .put("records", JSONObject().apply {
                records.toSortedMap().forEach { (key, value) -> put(key, value) }
            })
            .put("commonFields", AkkpsLocalCommonFieldMemory.snapshot(appContext).also {
                AkkpsLocalCommonFieldMemory.validateBackup(it).getOrThrow()
            })
    }

    fun validateBackup(value: JSONObject): Result<Unit> = runCatching {
        val version = value.optInt("version", -1)
        require(version in setOf(1, 2)) { "Unsupported AKKPS backup version." }
        if (version >= 2) {
            AkkpsLocalCommonFieldMemory.validateBackup(
                value.optJSONObject("commonFields") ?: error("AKKPS common-field backup is malformed.")
            ).getOrThrow()
        }
        val records = value.optJSONObject("records")
            ?: error("AKKPS backup records are malformed.")
        require(records.length() <= 250) { "AKKPS backup contains too many local records." }
        val keys = records.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val raw = records.get(key)
            require(raw is String && raw.length in 1..200_000) { "AKKPS backup record is invalid." }
            when {
                key.matches(boundaryKey) -> AkkpsBoundaryGeometry.fromJson(raw)
                key.matches(draftKey) -> AkkpsBoundaryDraftCodec.decode(raw)
                key == "akkps_runner_observed_module_inventory_v1" ->
                    AkkpsObservedModuleInventoryCodec.decode(raw)
                key == "akkps_runner_module_inventory_v1" ->
                    AkkpsModuleInventoryCodec.decode(raw)
                else -> error("AKKPS backup contains an unapproved local record key.")
            }
        }
    }

    fun restoreFromBackup(value: JSONObject): Result<Unit> = runCatching {
        validateBackup(value).getOrThrow()
        val records = value.getJSONObject("records")
        val values = linkedMapOf<String, String>()
        val keys = records.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            values[key] = records.getString(key)
        }
        encrypted.replaceAllWithPrefixes(values, prefixes).getOrThrow()
        if (value.optInt("version", -1) >= 2) {
            AkkpsLocalCommonFieldMemory.restoreSnapshot(appContext, value.getJSONObject("commonFields")).getOrThrow()
        }
    }
}
