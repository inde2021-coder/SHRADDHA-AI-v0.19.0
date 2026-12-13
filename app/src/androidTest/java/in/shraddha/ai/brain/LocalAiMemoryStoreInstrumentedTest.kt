package `in`.shraddha.ai.brain

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAiMemoryStoreInstrumentedTest {
    private fun restore(preferences: SharedPreferences, snapshot: Map<String, *>) {
        val editor = preferences.edit().clear()
        snapshot.forEach { (key, value) ->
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

    @Test fun migratesPlaintextLocalNotesOnlyAfterEncryptedSaveSucceeds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val vaultPrefs = context.getSharedPreferences("shraddha_secure_vault", Context.MODE_PRIVATE)
        val legacySnapshot = legacy.all.toMap()
        val vaultSnapshot = vaultPrefs.all.toMap()
        try {
            legacy.edit().clear().putString("notes", "private local notes").commit()
            vaultPrefs.edit().remove("slot_local_notes").commit()

            val loaded = LocalAiMemoryStore(context).load().getOrThrow()

            assertEquals("private local notes", loaded)
            assertFalse("Legacy plaintext note must be removed after encrypted save", legacy.contains("notes"))
            assertEquals("private local notes", SecureMemoryVault(context).loadSlot("local_notes").getOrThrow())
            val encryptedPayload = vaultPrefs.getString("slot_local_notes", null)
            assertNotNull(encryptedPayload)
            assertFalse(encryptedPayload!!.contains("private local notes"))
        } finally {
            restore(legacy, legacySnapshot)
            restore(vaultPrefs, vaultSnapshot)
        }
    }

    @Test fun savesNewLocalNotesOnlyToEncryptedVaultAndRemovesLegacyPlaintext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val vaultPrefs = context.getSharedPreferences("shraddha_secure_vault", Context.MODE_PRIVATE)
        val legacySnapshot = legacy.all.toMap()
        val vaultSnapshot = vaultPrefs.all.toMap()
        try {
            legacy.edit().clear().putString("notes", "old plaintext").commit()
            vaultPrefs.edit().remove("slot_local_notes").commit()

            LocalAiMemoryStore(context).save("new private note").getOrThrow()

            assertFalse(legacy.contains("notes"))
            assertEquals("new private note", SecureMemoryVault(context).loadSlot("local_notes").getOrThrow())
            val encryptedPayload = vaultPrefs.getString("slot_local_notes", null)
            assertNotNull(encryptedPayload)
            assertFalse(encryptedPayload!!.contains("new private note"))
        } finally {
            restore(legacy, legacySnapshot)
            restore(vaultPrefs, vaultSnapshot)
        }
    }
    @Test fun emptyEncryptedSlotRemainsAuthoritativeAndDoesNotResurrectLegacyNotes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacy = context.getSharedPreferences("shraddha_local_memory", Context.MODE_PRIVATE)
        val vaultPrefs = context.getSharedPreferences("shraddha_secure_vault", Context.MODE_PRIVATE)
        val legacySnapshot = legacy.all.toMap()
        val vaultSnapshot = vaultPrefs.all.toMap()
        try {
            assertTrue(SecureMemoryVault(context).saveSlot("local_notes", "").isSuccess)
            legacy.edit().clear().putString("notes", "stale plaintext").commit()

            assertEquals("", LocalAiMemoryStore(context).load().getOrThrow())

            assertFalse("Stale plaintext must be removed when an encrypted empty slot exists", legacy.contains("notes"))
            assertTrue(vaultPrefs.contains("slot_local_notes"))
        } finally {
            restore(legacy, legacySnapshot)
            restore(vaultPrefs, vaultSnapshot)
        }
    }

}
