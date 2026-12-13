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

    fun get(context: Context, provider: String): String =
        if (PasswordProtectedApiKeyVault.isConfigured(context)) PasswordProtectedApiKeyVault.get(context, provider)
        else getLegacy(context, provider)

    internal fun getLegacy(context: Context, provider: String): String =
        EncryptedFeatureStore(context.applicationContext).get(key(provider)).getOrThrow().trim().also {
            require(it.length <= 512 && it.all { character -> character.code in 0x21..0x7e }) {
                "Saved $provider API key contains invalid characters; encrypted data was preserved."
            }
        }

    fun save(context: Context, provider: String, value: String) {
        if (PasswordProtectedApiKeyVault.isConfigured(context)) {
            PasswordProtectedApiKeyVault.save(context, provider, value)
            return
        }
        saveLegacy(context, provider, value)
    }

    internal fun saveLegacy(context: Context, provider: String, value: String) {
        val clean = value.trim()
        require(clean.length <= 512 && clean.all { it.code in 0x21..0x7e }) {
            "API keys must contain at most 512 printable ASCII characters without whitespace or hidden controls."
        }
        val store = EncryptedFeatureStore(context.applicationContext)
        if (clean.isEmpty()) {
            check(store.remove(key(provider))) { "Could not remove the encrypted $provider API key." }
        } else {
            store.put(key(provider), clean).getOrThrow()
        }
    }

    fun has(context: Context, provider: String): Boolean =
        if (PasswordProtectedApiKeyVault.isConfigured(context)) PasswordProtectedApiKeyVault.has(context, provider)
        else getLegacy(context, provider).isNotEmpty()

    internal fun clearLegacy(context: Context, provider: String) = saveLegacy(context, provider, "")
}
