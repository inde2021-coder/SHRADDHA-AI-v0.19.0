package com.Lia.assistant.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Storage namespaces and Keystore aliases; defaults preserve existing production records. */
data class ApiKeyVaultStorageConfig(
    val passwordVaultPrefsName: String = "shraddha_password_api_vault",
    val geminiPrefsName: String = "nova_prefs",
    val geminiKeyAlias: String = "shraddha_gemini_api_key_v1",
    val featureStorePrefsName: String = "shraddha_feature_store",
    val featureStoreKeyAlias: String = "shraddha_feature_store_aes_v1"
) {
    init {
        listOf(passwordVaultPrefsName, geminiPrefsName, geminiKeyAlias, featureStorePrefsName, featureStoreKeyAlias)
            .forEach { require(it.matches(Regex("[A-Za-z0-9_.-]{1,120}"))) }
    }

    companion object {
        val DEFAULT = ApiKeyVaultStorageConfig()
    }
}

/**
 * Password-derived API-key vault foundation.
 *
 * Provider keys are encrypted with AES-256-GCM. PBKDF2-HMAC-SHA256 derives the
 * wrapping key from the user's password; no password or plaintext key is persisted.
 * The derived key exists only for the current app process and is zeroed by explicit lock().
 * It remains available across background/foreground transitions to avoid unexpected
 * credential lockouts; the user can lock it manually, and process death clears the session.
 */
object PasswordProtectedApiKeyVault {
    private const val SALT = "vault_salt"
    private const val CHECK = "vault_check"
    private const val CHECK_IV = "vault_check_iv"
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val MAX_ENCRYPTED_KEY_BYTES = 2048 * 4 + GCM_TAG_BYTES
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val CHECK_TEXT = "SHRADDHA_API_VAULT_V1"
    private val random = SecureRandom()
    private val sessionKeys = mutableMapOf<ApiKeyVaultStorageConfig, ByteArray>()

    private fun prefs(context: Context, storage: ApiKeyVaultStorageConfig): SharedPreferences =
        context.applicationContext.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)

    private fun sessionKey(storage: ApiKeyVaultStorageConfig): ByteArray? =
        sessionKeys[storage]

    @Synchronized
    @JvmOverloads
    fun isConfigured(
        context: Context,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): Boolean = prefs(context, storage).contains(SALT)

    @Synchronized
    @JvmOverloads
    fun isUnlocked(storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT): Boolean =
        sessionKey(storage) != null

    /** Reports whether encrypted key material exists without decrypting or unlocking it. */
    @Synchronized
    @JvmOverloads
    fun has(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): Boolean {
        val id = providerId(provider)
        check(isConfigured(context, storage)) { "API-key vault is not configured." }
        val store = prefs(context, storage)
        val ciphertext = store.getString("key_$id", null)
        val iv = store.getString("iv_$id", null)
        if (ciphertext == null && iv == null) return false
        require(!ciphertext.isNullOrBlank() && !iv.isNullOrBlank()) {
            "Saved $id key metadata is incomplete; existing data was preserved."
        }
        return true
    }

    @Synchronized
    @JvmOverloads
    fun create(
        context: Context,
        password: CharArray,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        val preferences = prefs(context, storage)
        require(!isConfigured(context, storage)) { "API-key vault is already configured." }
        require(preferences.all.isEmpty()) {
            "Incomplete API-key vault data already exists; refusing to replace or orphan encrypted records."
        }
        validatePassword(password)
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        var key: ByteArray? = null
        var encryptedCheck: Pair<ByteArray, ByteArray>? = null
        try {
            val derivedKey = derive(password, salt)
            key = derivedKey
            val checkRecord = encrypt(
                derivedKey, CHECK_TEXT.toByteArray(Charsets.UTF_8), "vault-check"
            )
            encryptedCheck = checkRecord
            val preferences = prefs(context, storage)
            val committed = preferences.edit()
                .putString(SALT, encode(salt))
                .putString(CHECK, encode(checkRecord.first))
                .putString(CHECK_IV, encode(checkRecord.second))
                .commit()
            if (!committed) {
                preferences.edit().remove(SALT).remove(CHECK).remove(CHECK_IV).commit()
                error("Could not create the API-key vault.")
            }
            sessionKeys[storage.passwordVaultPrefsName] = derivedKey.copyOf()
        } finally {
            encryptedCheck?.first?.fill(0)
            encryptedCheck?.second?.fill(0)
            key?.fill(0)
            salt.fill(0)
        }
    }

    @Synchronized
    @JvmOverloads
    fun unlock(
        context: Context,
        password: CharArray,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): Boolean {
        // A failed re-authentication must never leave an older unlocked session alive.
        sessionKeys.remove(storage)?.fill(0)
        try {
            validatePassword(password)
        } catch (_: Exception) {
            return false
        }
        val store = prefs(context, storage)
        val saltText = store.getString(SALT, null) ?: return false
        val checkText = store.getString(CHECK, null) ?: return false
        val ivText = store.getString(CHECK_IV, null) ?: return false
        val salt = try {
            decodeBounded(saltText, SALT_BYTES)
        } catch (_: Exception) {
            return false
        }
        if (salt.size != SALT_BYTES) {
            salt.fill(0)
            return false
        }
        val key = try {
            derive(password, salt)
        } catch (_: Exception) {
            salt.fill(0)
            return false
        }
        return try {
            val clear = decryptStoredRecord(
                key, checkText, ivText, "vault-check",
                CHECK_TEXT.toByteArray(Charsets.UTF_8).size + GCM_TAG_BYTES
            )
            try {
                if (!MessageDigest.isEqual(clear, CHECK_TEXT.toByteArray(Charsets.UTF_8))) return false
                sessionKeys.remove(storage.passwordVaultPrefsName)?.fill(0)
                sessionKeys[storage.passwordVaultPrefsName] = key.copyOf()
                true
            } finally {
                clear.fill(0)
            }
        } catch (_: Exception) {
            false
        } finally {
            salt.fill(0)
            key.fill(0)
        }
    }

    @Synchronized
    @JvmOverloads
    fun lock(storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT) {
        sessionKeys.remove(storage.passwordVaultPrefsName)?.fill(0)
    }

    @Synchronized
    @JvmOverloads
    fun save(
        context: Context,
        provider: String,
        apiKey: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        val id = providerId(provider)
        val key = requireUnlocked(storage)
        val value = apiKey.trim()
        validateApiKey(value)
        val store = prefs(context, storage)
        val previousKey = store.getString("key_$id", null)
        val previousIv = store.getString("iv_$id", null)
        if (value.isEmpty()) {
            if (!store.edit().remove("key_$id").remove("iv_$id").commit()) {
                val rollback = store.edit()
                if (previousKey == null) rollback.remove("key_$id") else rollback.putString("key_$id", previousKey)
                if (previousIv == null) rollback.remove("iv_$id") else rollback.putString("iv_$id", previousIv)
                rollback.commit()
                error("Could not remove the API key; the previous encrypted record was restored.")
            }
            return
        }
        val clear = value.toByteArray(Charsets.UTF_8)
        try {
            val encrypted = encrypt(key, clear, id)
            try {
                if (!store.edit()
                        .putString("key_$id", encode(encrypted.first))
                        .putString("iv_$id", encode(encrypted.second))
                        .commit()
                ) {
                    val rollback = store.edit()
                    if (previousKey == null) rollback.remove("key_$id") else rollback.putString("key_$id", previousKey)
                    if (previousIv == null) rollback.remove("iv_$id") else rollback.putString("iv_$id", previousIv)
                    rollback.commit()
                    error("Could not save the encrypted API key; the previous record was restored.")
                }
            } finally {
                encrypted.first.fill(0)
                encrypted.second.fill(0)
            }
        } finally {
            clear.fill(0)
        }
    }

    /** Persist a set of migrated keys in one preferences transaction. */
    @Synchronized
    @JvmOverloads
    fun saveAll(
        context: Context,
        values: Map<String, String>,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        val key = requireUnlocked(storage)
        val editor = prefs(context, storage).edit()
        val encryptedRecords = mutableListOf<Pair<ByteArray, ByteArray>>()
        try {
            values.forEach { (provider, rawValue) ->
                val id = providerId(provider)
                val value = rawValue.trim()
                validateApiKey(value)
                if (value.isEmpty()) {
                    editor.remove("key_$id").remove("iv_$id")
                } else {
                    val clear = value.toByteArray(Charsets.UTF_8)
                    try {
                        val encrypted = encrypt(key, clear, id)
                        encryptedRecords += encrypted
                        editor.putString("key_$id", encode(encrypted.first))
                            .putString("iv_$id", encode(encrypted.second))
                    } finally {
                        clear.fill(0)
                    }
                }
            }
            check(editor.commit()) { "Could not migrate provider API keys." }
        } finally {
            encryptedRecords.forEach { (cipherText, iv) ->
                cipherText.fill(0)
                iv.fill(0)
            }
        }
    }

    @Synchronized
    @JvmOverloads
    fun get(
        context: Context,
        provider: String,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ): String {
        val id = providerId(provider)
        val key = requireUnlocked(storage)
        val store = prefs(context, storage)
        val cipherText = store.getString("key_$id", null)
        val ivText = store.getString("iv_$id", null)
        if (cipherText == null && ivText == null) return ""
        require(!cipherText.isNullOrBlank() && !ivText.isNullOrBlank()) {
            "Saved $id key metadata is incomplete; existing data was preserved."
        }
        val clear = decryptStoredRecord(key, cipherText, ivText, id, MAX_ENCRYPTED_KEY_BYTES)
        return try {
            String(clear, Charsets.UTF_8).also { stored ->
                require(stored.length <= 2048 && stored.all { it.code in 0x21..0x7e }) {
                    "Saved $id API key contains invalid characters; existing encrypted data was preserved."
                }
            }
        } finally {
            clear.fill(0)
        }
    }

    @Synchronized
    @JvmOverloads
    fun changePassword(
        context: Context,
        currentPassword: CharArray,
        newPassword: CharArray,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        require(unlock(context, currentPassword, storage)) { "Current vault password is incorrect." }
        validatePassword(newPassword)
        val store = prefs(context, storage)
        val originalEntries = store.all.mapValues { (name, value) ->
            value as? String ?: error("Unexpected non-text vault preference: $name")
        }
        val oldKey = requireUnlocked(storage).copyOf()
        val newSalt = ByteArray(SALT_BYTES).also(random::nextBytes)
        var newKey: ByteArray? = null
        try {
            val editor = store.edit()
            val derivedNewKey = derive(newPassword, newSalt)
            newKey = derivedNewKey
            val providers = store.all.keys
                .filter { it.startsWith("key_") || it.startsWith("iv_") }
                .map { it.removePrefix("key_").removePrefix("iv_") }
                .toSet()
            providers.forEach { id ->
                require(id.matches(Regex("[A-Z0-9_]{2,32}"))) {
                    "Saved provider identifier is malformed; existing encrypted records were preserved."
                }
                val cipherText = store.getString("key_$id", null)
                val ivText = store.getString("iv_$id", null)
                if (cipherText == null && ivText == null) return@forEach
                require(!cipherText.isNullOrBlank() && !ivText.isNullOrBlank()) {
                    "Incomplete encrypted key record: $id"
                }
                val clear = decryptStoredRecord(oldKey, cipherText, ivText, id, MAX_ENCRYPTED_KEY_BYTES)
                try {
                    val replacement = encrypt(derivedNewKey, clear, id)
                    try {
                        editor.putString("key_$id", encode(replacement.first))
                            .putString("iv_$id", encode(replacement.second))
                    } finally {
                        replacement.first.fill(0)
                        replacement.second.fill(0)
                    }
                } finally {
                    clear.fill(0)
                }
            }
            val checkRecord = encrypt(derivedNewKey, CHECK_TEXT.toByteArray(Charsets.UTF_8), "vault-check")
            try {
                editor.putString(SALT, encode(newSalt))
                    .putString(CHECK, encode(checkRecord.first))
                    .putString(CHECK_IV, encode(checkRecord.second))
                if (!editor.commit()) {
                    val rollback = store.edit().clear()
                    originalEntries.forEach { (name, value) -> rollback.putString(name, value) }
                    check(rollback.commit()) {
                        "Vault password update failed and the previous encrypted records could not be fully restored. Do not reset the vault."
                    }
                    error("Could not update vault password; the previous encrypted records were restored.")
                }
                sessionKeys.remove(storage.passwordVaultPrefsName)?.fill(0)
                sessionKeys[storage.passwordVaultPrefsName] = derivedNewKey.copyOf()
            } finally {
                checkRecord.first.fill(0)
                checkRecord.second.fill(0)
            }
        } finally {
            oldKey.fill(0)
            newKey?.fill(0)
            newSalt.fill(0)
        }
    }

    /** Forgotten passwords cannot be recovered; reset permanently deletes every stored key. */
    @Synchronized
    @JvmOverloads
    fun resetAndDeleteAllKeys(
        context: Context,
        storage: ApiKeyVaultStorageConfig = ApiKeyVaultStorageConfig.DEFAULT
    ) {
        lock(storage)
        check(prefs(context, storage).edit().clear().commit()) { "Could not reset the API-key vault." }
    }

    private fun requireUnlocked(storage: ApiKeyVaultStorageConfig): ByteArray =
        sessionKey(storage) ?: error("API-key vault is locked. Unlock it in AI API Key settings.")

    private fun validateApiKey(value: String) {
        require(value.length <= 2048 && value.all { it.code in 0x21..0x7e }) {
            "API keys must contain at most 2048 printable ASCII characters without whitespace or hidden controls."
        }
    }

    private fun validatePassword(password: CharArray) {
        require(password.size in 10..256) { "Use a vault password between 10 and 256 characters." }
        require(password.any { it.isLetter() } && password.any { it.isDigit() } &&
            password.none {
                it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
            }) {
            "Vault password must include a letter and a number, without hidden control characters."
        }
    }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun encrypt(key: ByteArray, clear: ByteArray, aad: String): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(clear) to cipher.iv
    }

    private fun decryptStoredRecord(
        key: ByteArray,
        ciphertextText: String,
        ivText: String,
        aad: String,
        maxCipherBytes: Int
    ): ByteArray {
        val encrypted = decodeBounded(ciphertextText, maxCipherBytes)
        try {
            require(encrypted.size in GCM_TAG_BYTES..maxCipherBytes) {
                "Encrypted vault record has an invalid size."
            }
            val iv = decodeBounded(ivText, GCM_IV_BYTES)
            try {
                require(iv.size == GCM_IV_BYTES) { "Encrypted vault record has an invalid IV." }
                return decrypt(key, encrypted, iv, aad)
            } finally {
                iv.fill(0)
            }
        } finally {
            encrypted.fill(0)
        }
    }

    private fun decrypt(key: ByteArray, encrypted: ByteArray, iv: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(encrypted)
    }

    private fun providerId(provider: String): String {
        val id = provider.trim().uppercase()
        require(id.matches(Regex("[A-Z0-9_]{2,32}"))) { "Invalid provider identifier." }
        return id
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    /** Reject oversized or malformed local preference values before Base64 allocates memory. */
    private fun decodeBounded(value: String, maxBytes: Int): ByteArray {
        require(maxBytes > 0)
        val maxEncodedChars = ((maxBytes + 2) / 3) * 4
        require(value.isNotEmpty() && value.length <= maxEncodedChars) {
            "Encrypted vault record exceeds its size limit."
        }
        val decoded = Base64.decode(value, Base64.NO_WRAP)
        if (decoded.size > maxBytes || Base64.encodeToString(decoded, Base64.NO_WRAP) != value) {
            decoded.fill(0)
            throw IllegalArgumentException("Encrypted vault record is oversized or not canonical Base64.")
        }
        return decoded
    }
}
