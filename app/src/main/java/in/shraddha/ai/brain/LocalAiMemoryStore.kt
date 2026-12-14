package `in`.shraddha.ai.brain

import android.content.Context

/**
 * Device-local user notes backed by the Android Keystore AES-GCM vault.
 * Migrates the former plaintext SharedPreferences value only after encryption succeeds.
 */
class LocalAiMemoryStore @JvmOverloads constructor(
    context: Context,
    secureVaultPreferenceName: String = "shraddha_secure_vault",
    secureVaultKeyAlias: String = "shraddha_memory_aes_v1",
    legacyPreferenceName: String = "shraddha_local_memory"
) {
    private val app = context.applicationContext
    private val vault = SecureMemoryVault(app, secureVaultPreferenceName, secureVaultKeyAlias)
    private val vaultPrefs = app.getSharedPreferences(secureVaultPreferenceName, Context.MODE_PRIVATE)
    private val legacyPrefs = app.getSharedPreferences(legacyPreferenceName, Context.MODE_PRIVATE)

    fun load(): Result<String> = runCatching {
        val hasEncryptedSlot = vaultPrefs.contains("slot_local_notes")
        val encrypted = vault.loadSlot("local_notes").getOrThrow()
        if (hasEncryptedSlot) {
            // Slot presence, not non-empty plaintext, makes the encrypted value authoritative.
            // This prevents an intentionally saved empty note from resurrecting stale legacy text.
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
