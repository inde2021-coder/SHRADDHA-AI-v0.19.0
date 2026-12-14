package com.Lia.assistant.data

import java.util.Locale
import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore

/** Provider credentials are encrypted with the app's Android Keystore-backed vault. */
object ProviderKeyStore {
    private fun key(provider: String): String {
        val id = provider.uppercase(Locale.ROOT)
        require(id in setOf("OPENAI", "GROQ", "CLAUDE", "PERPLEXITY"))
        return "ai_provider_api_key_$id"
    }

    @JvmOverloads
    fun get(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): String =
        if (PasswordProtectedApiKeyVault.isConfigured(context, storage)) PasswordProtectedApiKeyVault.get(context, provider, storage)
        else getLegacy(context, provider, storage)

    internal fun getLegacy(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): String =
        EncryptedFeatureStore(
            context.applicationContext,
            preferenceName = storage.featureStorePrefsName,
            keyAlias = storage.featureStoreKeyAlias
        ).get(key(provider)).getOrThrow().trim().also {
            require(it.length <= 512 && it.all { character -> character.code in 0x21..0x7e }) {
                "Saved $provider API key contains invalid characters; encrypted data was preserved."
            }
        }

    @JvmOverloads
    fun save(
        context: Context,
        provider: String,
        value: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        if (PasswordProtectedApiKeyVault.isConfigured(context, storage)) {
            PasswordProtectedApiKeyVault.save(context, provider, value, storage)
            return
        }
        saveLegacy(context, provider, value, storage)
    }

    internal fun saveLegacy(
        context: Context,
        provider: String,
        value: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        val clean = value.trim()
        require(clean.length <= 512 && clean.all { it.code in 0x21..0x7e }) {
            "API keys must contain at most 512 printable ASCII characters without whitespace or hidden controls."
        }
        val store = EncryptedFeatureStore(
            context.applicationContext,
            preferenceName = storage.featureStorePrefsName,
            keyAlias = storage.featureStoreKeyAlias
        )
        if (clean.isEmpty()) {
            check(store.remove(key(provider))) { "Could not remove the encrypted $provider API key." }
        } else {
            store.put(key(provider), clean).getOrThrow()
        }
    }

    @JvmOverloads
    fun has(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): Boolean =
        if (PasswordProtectedApiKeyVault.isConfigured(context, storage)) PasswordProtectedApiKeyVault.has(context, provider, storage)
        else getLegacy(context, provider, storage).isNotEmpty()

    internal fun clearLegacy(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) = saveLegacy(context, provider, "", storage)
}
