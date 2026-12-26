package com.Lia.assistant.data

import android.content.Context
import java.security.KeyStore
import java.util.UUID
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PasswordProtectedApiKeyVaultTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var storage: ApiKeyVaultStorageConfig

    private fun cleanupTestVault() {
        ApiKeyVaultMigration.resetAndDeleteAll(context, storage)
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(storage.geminiKeyAlias)
                deleteEntry(storage.featureStoreKeyAlias)
            }
        }
    }

    private fun createTestVault(password: CharArray) = PasswordProtectedApiKeyVault.create(context, password, storage)
    private fun isTestVaultConfigured() = PasswordProtectedApiKeyVault.isConfigured(context, storage)
    private fun isTestVaultUnlocked() = PasswordProtectedApiKeyVault.isUnlocked(storage)
    private fun lockTestVault() = PasswordProtectedApiKeyVault.lock(storage)
    private fun unlockTestVault(password: CharArray) = PasswordProtectedApiKeyVault.unlock(context, password, storage)
    private fun saveTestKey(provider: String, value: String) = PasswordProtectedApiKeyVault.save(context, provider, value, storage)
    private fun saveTestKeys(values: Map<String, String>) = PasswordProtectedApiKeyVault.saveAll(context, values, storage)
    private fun getTestKey(provider: String) = PasswordProtectedApiKeyVault.get(context, provider, storage)
    private fun hasTestKey(provider: String) = PasswordProtectedApiKeyVault.has(context, provider, storage)
    private fun changeTestVaultPassword(current: CharArray, next: CharArray) =
        PasswordProtectedApiKeyVault.changePassword(context, current, next, storage)
    private fun saveTestGeminiLegacyKey(value: String) = ApiKeyStore.saveKey(context, value, storage)
    private fun getTestGeminiKey() = ApiKeyStore.getKey(context, storage)
    private fun saveTestProviderLegacyKey(provider: String, value: String) = ProviderKeyStore.save(context, provider, value, storage)
    private fun getTestProviderKey(provider: String) = ProviderKeyStore.get(context, provider, storage)
    private fun hasTestProviderKey(provider: String) = ProviderKeyStore.has(context, provider, storage)
    private fun enableTestVault(password: CharArray) = ApiKeyVaultMigration.enable(context, password, storage)

    @Before
    fun resetBeforeTest() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        storage = ApiKeyVaultStorageConfig(
            passwordVaultPrefsName = "shraddha_test_password_api_vault_$suffix",
            geminiPrefsName = "shraddha_test_nova_prefs_$suffix",
            geminiKeyAlias = "shraddha_test_gemini_api_key_$suffix",
            featureStorePrefsName = "shraddha_test_feature_store_$suffix",
            featureStoreKeyAlias = "shraddha_test_feature_store_aes_$suffix"
        )
        cleanupTestVault()
    }

    @After
    fun resetAfterTest() {
        cleanupTestVault()
    }

    @Test
    fun vaultCreationRefusesToReplaceOrphanedEncryptedKeyRecords() {
        val prefs = context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
        prefs.edit().putString("key_GEMINI", "orphaned-ciphertext")
            .putString("iv_GEMINI", "orphaned-iv").commit()

        assertTrue(runCatching {
            createTestVault("Shraddha1234".toCharArray())
        }.isFailure)
        assertFalse(isTestVaultConfigured())
        assertEquals("orphaned-ciphertext", prefs.getString("key_GEMINI", null))
        assertEquals("orphaned-iv", prefs.getString("iv_GEMINI", null))
    }

    @Test
    fun passwordProtectsKeysAndSupportsRotationAndDeletion() {
        val firstPassword = "Shraddha1234".toCharArray()
        val secondPassword = "NewShraddha5678".toCharArray()

        createTestVault(firstPassword)
        assertTrue(isTestVaultConfigured())
        assertTrue(isTestVaultUnlocked())

        saveTestKey("GEMINI", "test-gemini-secret")
        saveTestKey("OPENAI", "test-openai-secret")
        assertEquals("test-gemini-secret", getTestKey("GEMINI"))

        lockTestVault()
        assertFalse(isTestVaultUnlocked())
        assertFalse(unlockTestVault("WrongPassword123".toCharArray()))
        assertTrue(unlockTestVault(firstPassword))
        assertEquals("test-openai-secret", getTestKey("OPENAI"))

        changeTestVaultPassword(firstPassword, secondPassword)
        lockTestVault()
        assertFalse(unlockTestVault(firstPassword))
        assertTrue(unlockTestVault(secondPassword))
        assertEquals("test-gemini-secret", getTestKey("GEMINI"))

        saveTestKey("GEMINI", "")
        assertEquals("", getTestKey("GEMINI"))
    }

    @Test
    fun migrationMovesExistingProviderKeysIntoPasswordVault() {
        saveTestGeminiLegacyKey("legacy-gemini-secret")
        saveTestProviderLegacyKey("OPENAI", "legacy-openai-secret")
        saveTestProviderLegacyKey("GROQ", "legacy-groq-secret")

        enableTestVault("Migrate12345".toCharArray())

        assertEquals("legacy-gemini-secret", getTestGeminiKey())
        assertEquals("legacy-openai-secret", getTestProviderKey("OPENAI"))
        assertEquals("legacy-groq-secret", getTestProviderKey("GROQ"))

        lockTestVault()
        assertFalse(runCatching { getTestProviderKey("OPENAI") }.isSuccess)
        assertTrue(unlockTestVault("Migrate12345".toCharArray()))
        assertEquals("legacy-openai-secret", getTestProviderKey("OPENAI"))
    }

    @Test
    fun rejectsNonPrintableApiKeysWithoutReplacingExistingCiphertext() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "valid-provider-key-123")
        assertTrue(runCatching {
            saveTestKey("GEMINI", "bad\nprovider-key")
        }.isFailure)
        assertTrue(runCatching {
            saveTestKey("GEMINI", "bad\u202Eprovider-key")
        }.isFailure)
        assertTrue(runCatching {
            saveTestKeys(mapOf(
                "OPENAI" to "valid-openai-key",
                "GROQ" to "bad\u0000key"
            ))
        }.isFailure)
        assertEquals("valid-provider-key-123", getTestKey("GEMINI"))
        assertFalse(hasTestKey("OPENAI"))
    }

    @Test
    fun lockedVaultRejectsKeyReadsAndWrites() {
        createTestVault("Shraddha1234".toCharArray())
        lockTestVault()

        val readFailure = runCatching { getTestKey("GEMINI") }
        val writeFailure = runCatching { saveTestKey("GEMINI", "secret") }

        assertTrue(readFailure.isFailure)
        assertTrue(writeFailure.isFailure)
    }
    @Test
    fun failedReauthenticationClearsPreviouslyUnlockedSession() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "test-secret")
        assertTrue(isTestVaultUnlocked())

        assertFalse(unlockTestVault("WrongPassword123".toCharArray()))
        assertFalse(isTestVaultUnlocked())
        assertTrue(runCatching { getTestKey("GEMINI") }.isFailure)
    }

    @Test
    fun incompleteEncryptedKeyRecordIsNotReportedAsMissingKey() {
        createTestVault("Shraddha1234".toCharArray())
        context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
            .edit().putString("iv_GEMINI", "orphaned-iv").commit()

        assertTrue(runCatching { getTestKey("GEMINI") }.isFailure)
    }

    @Test
    fun passwordRotationRejectsOrphanedIvWithoutOverwritingValidKeys() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "preserved-secret")
        context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
            .edit().putString("iv_OPENAI", "orphaned-iv").commit()

        assertTrue(runCatching {
            changeTestVaultPassword(
                "Shraddha1234".toCharArray(), "NewShraddha5678".toCharArray()
            )
        }.isFailure)
        assertEquals("preserved-secret", getTestKey("GEMINI"))
        lockTestVault()
        assertTrue(unlockTestVault("Shraddha1234".toCharArray()))
    }

    @Test
    fun passwordRotationRejectsMalformedProviderPreferenceIdentifiers() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "preserved-secret")
        context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
            .edit().putString("key_../escape", "malformed")
            .putString("iv_../escape", "malformed-iv").commit()

        assertTrue(runCatching {
            changeTestVaultPassword(
                "Shraddha1234".toCharArray(), "NewShraddha5678".toCharArray()
            )
        }.isFailure)
        assertEquals("preserved-secret", getTestKey("GEMINI"))
        lockTestVault()
        assertTrue(unlockTestVault("Shraddha1234".toCharArray()))
    }

    @Test
    fun configuredProviderPresenceCanBeReadWhileVaultIsLocked() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "gemini-secret")
        saveTestKey("GROQ", "groq-secret")
        lockTestVault()

        assertTrue(ApiKeyStore.hasKey(context, storage))
        assertTrue(hasTestProviderKey("GROQ"))
        assertFalse(hasTestProviderKey("OPENAI"))
        assertTrue(runCatching { getTestGeminiKey() }.isFailure)
    }

    @Test
    fun oversizedVaultMetadataIsRejectedBeforeBase64Decoding() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "preserved-secret")
        lockTestVault()
        context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
            .edit().putString("vault_salt", "A".repeat(100_000)).commit()

        assertFalse(unlockTestVault("Shraddha1234".toCharArray()))
        assertFalse(isTestVaultUnlocked())
    }

    @Test
    fun oversizedEncryptedProviderRecordIsRejected() {
        createTestVault("Shraddha1234".toCharArray())
        context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
            .edit().putString("key_GEMINI", "A".repeat(100_000))
            .putString("iv_GEMINI", "AAAAAAAAAAAAAAAA").commit()

        assertTrue(runCatching { getTestKey("GEMINI") }.isFailure)
    }

    @Test
    fun passwordLengthIsBoundedBeforeKeyDerivation() {
        val oversized = ("A1" + "x".repeat(255)).toCharArray()
        assertTrue(runCatching { createTestVault(oversized) }.isFailure)
        assertFalse(isTestVaultConfigured())
        oversized.fill('\u0000')

        val maximum = ("A1" + "x".repeat(254)).toCharArray()
        createTestVault(maximum)
        assertTrue(isTestVaultConfigured())
        maximum.fill('\u0000')
    }

    @Test
    fun rejectsHiddenUnicodeControlsInVaultPasswords() {
        assertTrue(runCatching {
            createTestVault("Password123\u202E".toCharArray())
        }.isFailure)
        assertFalse(isTestVaultConfigured())
        assertTrue(runCatching {
            createTestVault("Password123\u0000".toCharArray())
        }.isFailure)
    }

    @Test
    fun rejectsNonCanonicalBase64EncryptedProviderRecords() {
        createTestVault("Shraddha1234".toCharArray())
        saveTestKey("GEMINI", "preserved-secret")
        lockTestVault()
        val prefs = context.getSharedPreferences(storage.passwordVaultPrefsName, Context.MODE_PRIVATE)
        val encoded = prefs.getString("key_GEMINI", null) ?: error("Missing encrypted key")
        prefs.edit().putString("key_GEMINI", "$encoded\n").commit()
        assertTrue(runCatching {
            unlockTestVault("Shraddha1234".toCharArray())
            getTestKey("GEMINI")
        }.isFailure)
    }

    @Test
    fun unlockRejectsOversizedAndMalformedPasswordsBeforeDerivation() {
        createTestVault("Shraddha1234".toCharArray())
        lockTestVault()
        val oversized = ("A1" + "x".repeat(10_000)).toCharArray()
        assertFalse(unlockTestVault(oversized))
        assertFalse(isTestVaultUnlocked())
        oversized.fill('\u0000')
        assertFalse(unlockTestVault("Password123\u202E".toCharArray()))
        assertFalse(isTestVaultUnlocked())
    }

}
