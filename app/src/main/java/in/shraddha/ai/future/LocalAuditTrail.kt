package `in`.shraddha.ai.future

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import `in`.shraddha.ai.brain.EncryptedFeatureStore

/**
 * Device-local audit metadata encrypted at rest with Android Keystore AES-GCM.
 * Never records passwords, tokens, screen frames, raw biometrics or message bodies.
 * If encryption fails, append fails closed and no plaintext fallback is written.
 */
class LocalAuditTrail @JvmOverloads constructor(
    context: Context,
    private val store: EncryptedFeatureStore = EncryptedFeatureStore(context.applicationContext),
    legacyPreferenceName: String = "shraddha_audit_trail"
) {
    private val key = "security_audit_v2"
    private val legacyPrefs = context.applicationContext.getSharedPreferences(legacyPreferenceName, Context.MODE_PRIVATE)

    @Synchronized
    fun append(event: String, outcome: String, detail: String = ""): Result<Unit> = runCatching {
        // Purge historical plaintext before touching encrypted records.
        check(legacyPrefs.edit().remove("events").commit()) { "Could not purge legacy plaintext audit history" }
        val arr = JSONArray(store.get(key).getOrThrow().ifBlank { "[]" })
        arr.put(JSONObject()
            .put("at", System.currentTimeMillis())
            .put("event", event.filterNot { it.isISOControl() }.replace("|", "/").take(80))
            .put("outcome", outcome.filterNot { it.isISOControl() }.replace("|", "/").take(40))
            .put("detail", detail.filterNot { it.isISOControl() }.replace("|", "/").take(240)))
        while (arr.length() > 300) arr.remove(0)
        store.put(key, arr.toString()).getOrThrow()
    }

    @Synchronized
    fun exportText(): Result<String> = runCatching {
        check(legacyPrefs.edit().remove("events").commit()) { "Could not purge legacy plaintext audit history" }
        val arr = JSONArray(store.get(key).getOrThrow().ifBlank { "[]" })
        val text = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let {
                "${it.optLong("at")} | ${it.optString("event").filterNot { ch -> ch.isISOControl() }.replace("|", "/").take(80)} | ${it.optString("outcome").filterNot { ch -> ch.isISOControl() }.replace("|", "/").take(40)} | ${it.optString("detail").filterNot { ch -> ch.isISOControl() }.replace("|", "/").take(240)}"
            }
        }.joinToString("\n")
        validateExportText(text).getOrThrow()
        text
    }

    /** Exact local audit snapshot used only for best-effort restore rollback. */
    @Synchronized
    fun snapshotForRollback(): Result<String> = runCatching {
        val snapshot = store.get(key).getOrThrow().ifBlank { "[]" }
        validateRollbackSnapshot(snapshot)
        snapshot
    }

    /** Restores a previously captured local audit snapshot without the portable text-export cap. */
    @Synchronized
    fun restoreSnapshotForRollback(snapshot: String): Result<Unit> = runCatching {
        validateRollbackSnapshot(snapshot)
        check(legacyPrefs.edit().remove("events").commit()) { "Could not purge legacy plaintext audit history" }
        store.put(key, snapshot).getOrThrow()
    }

    private fun validateRollbackSnapshot(snapshot: String) {
        require(snapshot.length <= 100_000) { "Local audit rollback snapshot is too large" }
        val records = JSONArray(snapshot)
        require(records.length() <= 300) { "Local audit rollback snapshot contains too many records" }
        for (index in 0 until records.length()) {
            val record = records.getJSONObject(index)
            require(record.optLong("at") > 0L &&
                record.optString("event").isNotBlank() && record.optString("event").length <= 80 &&
                record.optString("outcome").isNotBlank() && record.optString("outcome").length <= 40 &&
                record.optString("detail").length <= 240) {
                "Local audit rollback snapshot contains an invalid record"
            }
        }
    }

    /**
     * Replaces the local audit history from a decrypted user backup.
     * Input is bounded and every row is normalized before the encrypted slot changes.
     */
    fun validateExportText(text: String): Result<Unit> = runCatching {
        parseExportText(text)
        Unit
    }

    @Synchronized
    fun restoreExportText(text: String): Result<Unit> = runCatching {
        val parsed = parseExportText(text)
        check(legacyPrefs.edit().remove("events").commit()) { "Could not purge legacy plaintext audit history" }
        store.put(key, parsed.toString()).getOrThrow()
    }

    private fun parseExportText(text: String): JSONArray {
        require(text.length <= 80_000) { "Audit backup is too large" }
        val inputBytes = text.toByteArray(Charsets.UTF_8)
        try {
            require(inputBytes.size <= 80_000) { "Audit backup exceeds its UTF-8 size limit" }
        } finally {
            inputBytes.fill(0)
        }
        val rows = if (text.isBlank()) emptyList() else text.split('\n')
        require(rows.size <= 300) { "Audit backup contains too many records" }
        val parsed = JSONArray()
        rows.forEach { row ->
            val delimiter = " | "
            val delimiterCount = row.windowed(delimiter.length).count { it == delimiter }
            require(delimiterCount == 3) { "Audit backup contains a malformed record" }
            val parts = row.split(delimiter, limit = 4)
            require(parts.size == 4) { "Audit backup contains a malformed record" }
            val at = parts[0].toLongOrNull() ?: error("Audit timestamp is invalid")
            require(at in 1L..(System.currentTimeMillis() + 86_400_000L)) {
                "Audit timestamp is outside the allowed range"
            }
            val event = parts[1].filterNot { it.isISOControl() }.replace("|", "/").take(80)
            val outcome = parts[2].filterNot { it.isISOControl() }.replace("|", "/").take(40)
            val detail = parts[3].filterNot { it.isISOControl() }.replace("|", "/").take(240)
            require(event.isNotBlank() && outcome.isNotBlank()) { "Audit event and outcome are required" }
            parsed.put(JSONObject().put("at", at).put("event", event).put("outcome", outcome).put("detail", detail))
        }
        return parsed
    }

    @Synchronized
    fun clear(): Boolean {
        val legacyPurged = legacyPrefs.edit().remove("events").commit()
        return legacyPurged && store.remove(key)
    }
}
