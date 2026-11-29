package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureMemoryVaultInstrumentedTest {
    @Test fun migratesLegacyEncryptedMemoryAndPurgesStalePlaintextSlot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("shraddha_secure_vault", Context.MODE_PRIVATE)
        val old = preferences.all.toMap()
        val vault = SecureMemoryVault(context)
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
            val editor = preferences.edit().clear()
            old.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit())
        }
    }
}
