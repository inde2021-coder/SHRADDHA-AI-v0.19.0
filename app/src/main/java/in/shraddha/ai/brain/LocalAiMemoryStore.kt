package `in`.shraddha.ai.brain

import android.content.Context

/**
 * Device-local user notes backed by the Android Keystore AES-GCM vault.
 * Migrates the former plaintext SharedPreferences value only after encryption succeeds.
 */
class LocalAiMemoryStore(context: Context) {
    private val app = context.applicationContext
    private val vault = SecureMemoryVault(app)
    private val legacyPrefs = app.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)

    fun load(): Result<String> = runCatching {
        val encrypted = vault.loadSlot("local_notes").getOrThrow()
        if (encrypted.isNotEmpty()) {
            // The encrypted slot is authoritative; retry legacy cleanup on every load.
            check(legacyPrefs.edit().remove("notes").commit()) {
                "Encrypted local memory loaded, but legacy plaintext cleanup failed."
            }
            return@runCatching encrypted
        }

        val legacy = legacyPrefs.getString("notes", null)
        if (legacy.isNullOrBlank()) {
            check(legacyPrefs.edit().remove("notes").commit()) {
                "Could not clear the empty legacy local-memory value."
            }
            return@runCatching ""
        }

        val safeText = legacy.take(8000)
        vault.saveSlot("local_notes", safeText).getOrThrow()
        check(legacyPrefs.edit().remove("notes").commit()) {
            "Encrypted local memory was saved, but legacy plaintext cleanup failed."
        }
        safeText
    }

    fun save(raw: String): Result<Unit> = runCatching {
        val safeText = raw.take(8000)
        vault.saveSlot("local_notes", safeText).getOrThrow()
        check(legacyPrefs.edit().remove("notes").commit()) {
            "Encrypted local memory was saved, but legacy plaintext cleanup failed."
        }
    }
}
