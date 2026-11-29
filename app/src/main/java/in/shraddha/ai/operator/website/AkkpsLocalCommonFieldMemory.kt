package `in`.shraddha.ai.operator.website

import android.content.Context
import org.json.JSONObject

/**
 * Device-local memory for stable AKKPS administrative defaults.
 * Deliberately excludes farmer identity, phone, plot IDs, survey numbers and measurements.
 */
internal object AkkpsLocalCommonFieldMemory {
    private const val PREFS = "akkps_local_common_fields"
    private const val KEY_VALUES = "verified_defaults"

    private val allowedKeys = setOf(
        "district", "जिला",
        "block", "विकासखंड", "विकास खंड",
        "tehsil", "तहसील"
    )

    fun normalize(value: String): String =
        value.trim().lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()

    fun isReusableCommonField(label: String): Boolean =
        normalize(label) in allowedKeys

    fun rememberVerified(context: Context, values: List<Pair<String, String>>): Result<Unit> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_VALUES, "{}").orEmpty()
        require(raw.length <= 4_096) { "AKKPS common-field storage exceeds its limit; existing defaults were preserved." }
        val saved = JSONObject(raw)
        validateBackup(saved).getOrThrow()
        values.forEach { (field, value) ->
            val key = normalize(field)
            val cleanValue = value.trim()
            if (key in allowedKeys.map(::normalize) && cleanValue.isNotBlank() &&
                cleanValue.length <= 100 && cleanValue.none { it.isISOControl() }) {
                saved.put(key, cleanValue)
            }
        }
        validateBackup(saved).getOrThrow()
        check(prefs.edit().putString(KEY_VALUES, saved.toString()).commit()) {
            "Could not save AKKPS common-field defaults; existing defaults were preserved."
        }
    }

    fun exportForBackup(context: Context): Result<JSONObject> = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VALUES, "{}").orEmpty()
        require(raw.length <= 4_096) { "AKKPS common-field storage exceeds its backup limit." }
        val value = JSONObject(raw)
        validateBackup(value).getOrThrow()
        value
    }

    fun validateBackup(value: JSONObject): Result<Unit> = runCatching {
        require(value.length() <= allowedKeys.size) { "AKKPS common-field backup contains too many defaults." }
        val normalizedKeys = mutableSetOf<String>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            val key = normalize(rawKey)
            val rawValue = value.get(rawKey)
            require(key in allowedKeys.map(::normalize)) { "AKKPS backup contains an unsupported common-field name." }
            require(normalizedKeys.add(key)) { "AKKPS backup contains duplicate common-field names." }
            require(rawValue is String && rawValue == rawValue.trim() &&
                rawValue.isNotBlank() && rawValue.length <= 100 &&
                rawValue.none { it.isISOControl() }) {
                "AKKPS common-field value is invalid."
            }
        }
    }

    fun restoreSnapshot(context: Context, value: JSONObject): Result<Unit> = runCatching {
        validateBackup(value).getOrThrow()
        val safe = JSONObject()
        val keys = value.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            safe.put(normalize(rawKey), value.getString(rawKey))
        }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_VALUES, safe.toString()).commit()) {
            "Could not restore AKKPS common-field defaults."
        }
    }

    fun snapshot(context: Context): JSONObject {
        val saved = runCatching {
            JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_VALUES, "{}").orEmpty())
        }.getOrElse { JSONObject() }
        val safe = JSONObject()
        saved.keys().forEach { key ->
            val normalized = normalize(key)
            val value = saved.optString(key).trim()
            if (normalized in allowedKeys && value.isNotBlank() && value.length <= 100) {
                safe.put(normalized, value)
            }
        }
        return safe
    }
}
