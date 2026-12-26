package `in`.shraddha.ai.brain

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAiMemoryStoreInstrumentedTest {
    private data class IsolatedMemory(
        val store: LocalAiMemoryStore,
        val vault: SecureMemoryVault,
        val legacy: SharedPreferences,
        val vaultPrefs: SharedPreferences,
        val alias: String
    )

    private fun isolatedMemory(context: Context): IsolatedMemory {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val legacyName = "shraddha_test_local_memory_$suffix"
        val vaultName = "shraddha_test_secure_vault_$suffix"
        val alias = "shraddha_test_memory_aes_$suffix"
        return IsolatedMemory(
            store = LocalAiMemoryStore(context, vaultName, alias, legacyName),
            vault = SecureMemoryVault(context, vaultName, alias),
            legacy = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE),
            vaultPrefs = context.getSharedPreferences(vaultName, Context.MODE_PRIVATE),
            alias = alias
        )
    }

    private fun cleanup(memory: IsolatedMemory) {
        memory.legacy.edit().clear().commit()
        memory.vaultPrefs.edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(memory.alias)
            }
        }
    }

    @Test
    fun migratesPlaintextLocalNotesOnlyAfterEncryptedSaveSucceeds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val memory = isolatedMemory(context)
        try {
            memory.legacy.edit().putString("notes", "private local notes").commit()
            memory.vaultPrefs.edit().remove("slot_local_notes").commit()

            val loaded = memory.store.load().getOrThrow()

            assertEquals("private local notes", loaded)
            assertFalse("Legacy plaintext note must be removed after encrypted save", memory.legacy.contains("notes"))
            assertEquals("private local notes", memory.vault.loadSlot("local_notes").getOrThrow())
            val encryptedPayload = memory.vaultPrefs.getString("slot_local_notes", null)
            assertNotNull(encryptedPayload)
            assertFalse(encryptedPayload!!.contains("private local notes"))
        } finally {
            cleanup(memory)
        }
    }

    @Test
    fun savesNewLocalNotesOnlyToEncryptedVaultAndRemovesLegacyPlaintext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val memory = isolatedMemory(context)
        try {
            memory.legacy.edit().putString("notes", "old plaintext").commit()
            memory.vaultPrefs.edit().remove("slot_local_notes").commit()

            memory.store.save("new private note").getOrThrow()

            assertFalse(memory.legacy.contains("notes"))
            assertEquals("new private note", memory.vault.loadSlot("local_notes").getOrThrow())
            val encryptedPayload = memory.vaultPrefs.getString("slot_local_notes", null)
            assertNotNull(encryptedPayload)
            assertFalse(encryptedPayload!!.contains("new private note"))
        } finally {
            cleanup(memory)
        }
    }

    @Test
    fun emptyEncryptedSlotRemainsAuthoritativeAndDoesNotResurrectLegacyNotes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val memory = isolatedMemory(context)
        try {
            assertTrue(memory.vault.saveSlot("local_notes", "").isSuccess)
            memory.legacy.edit().putString("notes", "stale plaintext").commit()

            assertEquals("", memory.store.load().getOrThrow())

            assertFalse("Stale plaintext must be removed when an encrypted empty slot exists", memory.legacy.contains("notes"))
            assertTrue(memory.vaultPrefs.contains("slot_local_notes"))
        } finally {
            cleanup(memory)
        }
    }
}
