package `in`.shraddha.ai.cloud

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject

/** Portable, passphrase-envelope-ready export for explicit people, care-log and task records. */
class DeviceUserRecordsBackupStore(context: Context) {
    private val encrypted = EncryptedFeatureStore(context.applicationContext)
    private val prefixes = setOf("person_directory", "kids_profile", "kids_care_log", "task_inbox")

    fun exportForBackup(): Result<JSONObject> = runCatching {
        val records = encrypted.getAllWithPrefixes(prefixes).getOrThrow()
        DeviceRecoveryBundle.validatePortableUserRecords(records).getOrThrow()
        JSONObject().put("version", 1).put("records", JSONObject().apply {
            records.toSortedMap().forEach { (key, value) -> put(key, value) }
        })
    }

    fun validateBackup(value: JSONObject): Result<Unit> = runCatching {
        require(value.optInt("version", -1) == 1) { "Unsupported device user-record backup version." }
        val source = value.optJSONObject("records")
            ?: error("Device user-record backup is malformed.")
        require(source.length() <= prefixes.size)
        val records = linkedMapOf<String, String>()
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val raw = source.get(key)
            require(raw is String && raw.length <= 200_000) { "Device user-record payload is invalid." }
            records[key] = raw
        }
        DeviceRecoveryBundle.validatePortableUserRecords(records).getOrThrow()
    }

    fun restoreFromBackup(value: JSONObject): Result<Unit> = runCatching {
        validateBackup(value).getOrThrow()
        val source = value.getJSONObject("records")
        val records = linkedMapOf<String, String>()
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            records[key] = source.getString(key)
        }
        encrypted.replaceAllWithPrefixes(records, prefixes).getOrThrow()
    }
}
