package com.Lia.assistant.data

import android.content.Context
import java.security.KeyStore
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
    private val storage = ApiKeyVaultStorageConfig(
        passwordVaultPrefsName = "shraddha_test_password_api_vault",
        geminiPrefsName = "shraddha_test_nova_prefs",
        geminiKeyAlias = "shraddha_test_gemini_api_key_v1",
        featureStorePrefsName = "shraddha_test_feature_store",
        featureStoreKeyAlias = "shraddha_test_feature_store_aes_v1"
    )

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

    private fun createTestVault(password: CharArray) = createTestVault(password, storage)
    private fun isTestVaultConfigured() = PasswordProtectedApiKeyVault.isConfigured(context, storage)
    private fun isTestVaultUnlocked() = PasswordProtectedApiKeyVault.isUnlocked(storage)
    private fun lockTestVault() = PasswordProtectedApiKeyVault.lock(storage)
    private fun unlockTestVault(password: CharArray) = unlockTestVault(password, storage)
    private fun saveTestKey(provider: String, value: String) = saveTestKey(provider, value, storage)
    private fun saveTestKeys(values: Map<String, String>) = PasswordProtectedApiKeyVault.saveAll(context, values, storage)
    private fun getTestKey(provider: String) = getTestKey(provider, storage)
    private fun hasTestKey(provider: String) = hasTestKey(provider, storage)
    private fun changeTestVaultPassword(current: CharArray, next: CharArray) =
        changeTestVaultPassword(current, next, storage)
    private fun saveTestGeminiLegacyKey(value: String) = saveTestGeminiLegacyKey(value, storage)
    private fun getTestGeminiKey() = ApiKeyStore.getKey(context, storage)
    private fun saveTestProviderLegacyKey(provider: String, value: String) = saveTestProviderLegacyKey(provider, value, storage)
    private fun getTestProviderKey(provider: String) = getTestProviderKey(provider, storage)
    private fun hasTestProviderKey(provider: String) = hasTestProviderKey(provider, storage)
    private fun enableTestVault(password: CharArray) = enableTestVault(password, storage)

    @Before
    fun resetBeforeTest() {
        cleanupTestVault()
    }

    @After
    fun resetAfterTest() {
        ApiKeyVaultMigration.resetAndDeleteAll(context)
    }

    @Test
    fun vaultCreationRefusesToReplaceOrphanedEncryptedKeyRecords() {
        val prefs = context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
        prefs.edit().putString("key_GEMINI", "orphaned-ciphertext")
            .putString("iv_GEMINI", "orphaned-iv").commit()

        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        }.isFailure)
        assertFalse(isTestVaultConfigured())
        assertEquals("orphaned-ciphertext", prefs.getString("key_GEMINI", null))
        assertEquals("orphaned-iv", prefs.getString("iv_GEMINI", null))
    }

    @Test
    fun passwordProtectsKeysAndSupportsRotationAndDeletion() {
        val firstPassword = "Shraddha1234".toCharArray()
        val secondPassword = "NewShraddha5678".toCharArray()

        PasswordProtectedApiKeyVault.create(context, firstPassword)
        assertTrue(PasswordProtectedApiKeyVault.isConfigured(context))
        assertTrue(isTestVaultUnlocked())

        PasswordProtectedApiKeyVault.save(context, "GEMINI", "test-gemini-secret")
        PasswordProtectedApiKeyVault.save(context, "OPENAI", "test-openai-secret")
        assertEquals("test-gemini-secret", PasswordProtectedApiKeyVault.get(context, "GEMINI"))

        lockTestVault()
        assertFalse(PasswordProtectedApiKeyVault.isUnlocked())
        assertFalse(PasswordProtectedApiKeyVault.unlock(context, "WrongPassword123".toCharArray()))
        assertTrue(PasswordProtectedApiKeyVault.unlock(context, firstPassword))
        assertEquals("test-openai-secret", PasswordProtectedApiKeyVault.get(context, "OPENAI"))

        PasswordProtectedApiKeyVault.changePassword(context, firstPassword, secondPassword)
        PasswordProtectedApiKeyVault.lock()
        assertFalse(PasswordProtectedApiKeyVault.unlock(context, firstPassword))
        assertTrue(PasswordProtectedApiKeyVault.unlock(context, secondPassword))
        assertEquals("test-gemini-secret", PasswordProtectedApiKeyVault.get(context, "GEMINI"))

        PasswordProtectedApiKeyVault.save(context, "GEMINI", "")
        assertEquals("", PasswordProtectedApiKeyVault.get(context, "GEMINI"))
    }

    @Test
    fun migrationMovesExistingProviderKeysIntoPasswordVault() {
        ApiKeyStore.saveKey(context, "legacy-gemini-secret")
        ProviderKeyStore.save(context, "OPENAI", "legacy-openai-secret")
        ProviderKeyStore.save(context, "GROQ", "legacy-groq-secret")

        ApiKeyVaultMigration.enable(context, "Migrate12345".toCharArray())

        assertEquals("legacy-gemini-secret", getTestGeminiKey())
        assertEquals("legacy-openai-secret", ProviderKeyStore.get(context, "OPENAI"))
        assertEquals("legacy-groq-secret", ProviderKeyStore.get(context, "GROQ"))

        PasswordProtectedApiKeyVault.lock()
        assertFalse(runCatching { ProviderKeyStore.get(context, "OPENAI") }.isSuccess)
        assertTrue(PasswordProtectedApiKeyVault.unlock(context, "Migrate12345".toCharArray()))
        assertEquals("legacy-openai-secret", ProviderKeyStore.get(context, "OPENAI"))
    }

    @Test
    fun rejectsNonPrintableApiKeysWithoutReplacingExistingCiphertext() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "valid-provider-key-123")
        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.save(context, "GEMINI", "bad\nprovider-key")
        }.isFailure)
        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.save(context, "GEMINI", "bad\u202Eprovider-key")
        }.isFailure)
        assertTrue(runCatching {
            saveTestKeys(mapOf(
                "OPENAI" to "valid-openai-key",
                "GROQ" to "bad\u0000key"
            ))
        }.isFailure)
        assertEquals("valid-provider-key-123", PasswordProtectedApiKeyVault.get(context, "GEMINI"))
        assertFalse(PasswordProtectedApiKeyVault.has(context, "OPENAI"))
    }

    @Test
    fun lockedVaultRejectsKeyReadsAndWrites() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.lock()

        val readFailure = runCatching { PasswordProtectedApiKeyVault.get(context, "GEMINI") }
        val writeFailure = runCatching { PasswordProtectedApiKeyVault.save(context, "GEMINI", "secret") }

        assertTrue(readFailure.isFailure)
        assertTrue(writeFailure.isFailure)
    }
    @Test
    fun failedReauthenticationClearsPreviouslyUnlockedSession() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "test-secret")
        assertTrue(PasswordProtectedApiKeyVault.isUnlocked())

        assertFalse(PasswordProtectedApiKeyVault.unlock(context, "WrongPassword123".toCharArray()))
        assertFalse(PasswordProtectedApiKeyVault.isUnlocked())
        assertTrue(runCatching { PasswordProtectedApiKeyVault.get(context, "GEMINI") }.isFailure)
    }

    @Test
    fun incompleteEncryptedKeyRecordIsNotReportedAsMissingKey() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
            .edit().putString("iv_GEMINI", "orphaned-iv").commit()

        assertTrue(runCatching { PasswordProtectedApiKeyVault.get(context, "GEMINI") }.isFailure)
    }

    @Test
    fun passwordRotationRejectsOrphanedIvWithoutOverwritingValidKeys() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "preserved-secret")
        context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
            .edit().putString("iv_OPENAI", "orphaned-iv").commit()

        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.changePassword(
                context, "Shraddha1234".toCharArray(), "NewShraddha5678".toCharArray()
            )
        }.isFailure)
        assertEquals("preserved-secret", PasswordProtectedApiKeyVault.get(context, "GEMINI"))
        PasswordProtectedApiKeyVault.lock()
        assertTrue(PasswordProtectedApiKeyVault.unlock(context, "Shraddha1234".toCharArray()))
    }

    @Test
    fun passwordRotationRejectsMalformedProviderPreferenceIdentifiers() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "preserved-secret")
        context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
            .edit().putString("key_../escape", "malformed")
            .putString("iv_../escape", "malformed-iv").commit()

        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.changePassword(
                context, "Shraddha1234".toCharArray(), "NewShraddha5678".toCharArray()
            )
        }.isFailure)
        assertEquals("preserved-secret", PasswordProtectedApiKeyVault.get(context, "GEMINI"))
        PasswordProtectedApiKeyVault.lock()
        assertTrue(PasswordProtectedApiKeyVault.unlock(context, "Shraddha1234".toCharArray()))
    }

    @Test
    fun configuredProviderPresenceCanBeReadWhileVaultIsLocked() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "gemini-secret")
        PasswordProtectedApiKeyVault.save(context, "GROQ", "groq-secret")
        PasswordProtectedApiKeyVault.lock()

        assertTrue(ApiKeyStore.hasKey(context, storage))
        assertTrue(ProviderKeyStore.has(context, "GROQ"))
        assertFalse(ProviderKeyStore.has(context, "OPENAI"))
        assertTrue(runCatching { ApiKeyStore.getKey(context) }.isFailure)
    }

    @Test
    fun oversizedVaultMetadataIsRejectedBeforeBase64Decoding() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "preserved-secret")
        PasswordProtectedApiKeyVault.lock()
        context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
            .edit().putString("vault_salt", "A".repeat(100_000)).commit()

        assertFalse(PasswordProtectedApiKeyVault.unlock(context, "Shraddha1234".toCharArray()))
        assertFalse(PasswordProtectedApiKeyVault.isUnlocked())
    }

    @Test
    fun oversizedEncryptedProviderRecordIsRejected() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
            .edit().putString("key_GEMINI", "A".repeat(100_000))
            .putString("iv_GEMINI", "AAAAAAAAAAAAAAAA").commit()

        assertTrue(runCatching { PasswordProtectedApiKeyVault.get(context, "GEMINI") }.isFailure)
    }

    @Test
    fun passwordLengthIsBoundedBeforeKeyDerivation() {
        val oversized = ("A1" + "x".repeat(255)).toCharArray()
        assertTrue(runCatching { PasswordProtectedApiKeyVault.create(context, oversized) }.isFailure)
        assertFalse(PasswordProtectedApiKeyVault.isConfigured(context))
        oversized.fill('\u0000')

        val maximum = ("A1" + "x".repeat(254)).toCharArray()
        PasswordProtectedApiKeyVault.create(context, maximum)
        assertTrue(PasswordProtectedApiKeyVault.isConfigured(context))
        maximum.fill('\u0000')
    }

    @Test
    fun rejectsHiddenUnicodeControlsInVaultPasswords() {
        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.create(context, "Password123\u202E".toCharArray())
        }.isFailure)
        assertFalse(PasswordProtectedApiKeyVault.isConfigured(context))
        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.create(context, "Password123\u0000".toCharArray())
        }.isFailure)
    }

    @Test
    fun rejectsNonCanonicalBase64EncryptedProviderRecords() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.save(context, "GEMINI", "preserved-secret")
        PasswordProtectedApiKeyVault.lock()
        val prefs = context.getSharedPreferences("shraddha_password_api_vault", Context.MODE_PRIVATE)
        val encoded = prefs.getString("key_GEMINI", null) ?: error("Missing encrypted key")
        prefs.edit().putString("key_GEMINI", "$encoded\n").commit()
        assertTrue(runCatching {
            PasswordProtectedApiKeyVault.unlock(context, "Shraddha1234".toCharArray())
            PasswordProtectedApiKeyVault.get(context, "GEMINI")
        }.isFailure)
    }

    @Test
    fun unlockRejectsOversizedAndMalformedPasswordsBeforeDerivation() {
        PasswordProtectedApiKeyVault.create(context, "Shraddha1234".toCharArray())
        PasswordProtectedApiKeyVault.lock()
        val oversized = ("A1" + "x".repeat(10_000)).toCharArray()
        assertFalse(PasswordProtectedApiKeyVault.unlock(context, oversized))
        assertFalse(PasswordProtectedApiKeyVault.isUnlocked())
        oversized.fill('\u0000')
        assertFalse(PasswordProtectedApiKeyVault.unlock(context, "Password123\u202E".toCharArray()))
        assertFalse(PasswordProtectedApiKeyVault.isUnlocked())
    }

}
