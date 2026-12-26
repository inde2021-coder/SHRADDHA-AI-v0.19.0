package com.Lia.assistant.data

import android.content.Context

/**
 * Moves existing encrypted provider entries into the password-derived vault.
 * The old Android Keystore-backed copies are removed only after every value is
 * successfully encrypted and verified in the new vault.
 */
object ApiKeyVaultMigration {
    private val providers = listOf("OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")

    @Synchronized
    @JvmOverloads
    fun enable(
        context: Context,
        password: CharArray,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        require(!PasswordProtectedApiKeyVault.isConfigured(context, storage)) { "Password protection is already enabled." }
        val existing = linkedMapOf<String, String>()
        existing["GEMINI"] = ApiKeyStore.getLegacyKey(context, storage)
        providers.forEach { provider -> existing[provider] = ProviderKeyStore.getLegacy(context, provider, storage) }

        try {
            PasswordProtectedApiKeyVault.create(context, password, storage)
            try {
                PasswordProtectedApiKeyVault.saveAll(context, existing, storage)
                existing.forEach { (provider, value) ->
                    if (value.isNotBlank()) {
                        check(PasswordProtectedApiKeyVault.get(context, provider, storage) == value) {
                            "Could not verify the migrated $provider API key."
                        }
                    }
                }
            } catch (error: Exception) {
                PasswordProtectedApiKeyVault.resetAndDeleteAllKeys(context, storage)
                throw IllegalStateException("Could not migrate existing provider keys. Your previous encrypted keys were left unchanged.", error)
            }

            // Remove old encrypted copies only after all new records are committed and verified.
            try {
                ApiKeyStore.clearLegacyKey(context, storage)
                providers.forEach { ProviderKeyStore.clearLegacy(context, it, storage) }
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Vault is enabled and verified, but an old encrypted copy could not be cleaned up. Keep this password and contact support before resetting.",
                    error
                )
            }
        } finally {
            // Drop migration references promptly; immutable String contents cannot be zeroed.
            existing.clear()
        }
    }

    @Synchronized
    @JvmOverloads
    fun resetAndDeleteAll(
        context: Context,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        PasswordProtectedApiKeyVault.resetAndDeleteAllKeys(context, storage)
        // Remove any pre-migration leftovers as part of an explicit destructive reset.
        ApiKeyStore.clearLegacyKey(context, storage)
        providers.forEach { ProviderKeyStore.clearLegacy(context, it, storage) }
    }
}
