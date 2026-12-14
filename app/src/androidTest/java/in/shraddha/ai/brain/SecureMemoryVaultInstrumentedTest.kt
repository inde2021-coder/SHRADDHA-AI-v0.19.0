package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureMemoryVaultInstrumentedTest {
    @Test
    fun migratesLegacyEncryptedMemoryAndPurgesStalePlaintextSlot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_secure_vault_$suffix"
        val keyAlias = "shraddha_test_memory_aes_$suffix"
        val preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
        val vault = SecureMemoryVault(context, preferenceName, keyAlias)
        try {
            assertTrue(vault.save("legacy encrypted recap").isSuccess)
            val legacyCiphertext = preferences.getString("slot_memory", null)
                ?: error("Encrypted memory slot was not created")
            assertTrue(preferences.edit().remove("slot_memory").putString("memory", legacyCiphertext).commit())

            assertEquals("legacy encrypted recap", vault.load().getOrThrow())
            assertTrue(preferences.contains("slot_memory"))
            assertFalse("Migrated legacy memory must be removed", preferences.contains("memory"))

            val staleLegacyCiphertext = preferences.getString("slot_memory", null)
                ?: error("Migrated memory slot is missing")
            assertTrue(vault.save("current encrypted recap").isSuccess)
            assertTrue(preferences.edit().putString("memory", staleLegacyCiphertext).commit())

            assertEquals("current encrypted recap", vault.load().getOrThrow())
            assertFalse("Stale legacy slot must be purged when the new slot is authoritative", preferences.contains("memory"))
        } finally {
            preferences.edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(keyAlias)
                }
            }
        }
    }
}
