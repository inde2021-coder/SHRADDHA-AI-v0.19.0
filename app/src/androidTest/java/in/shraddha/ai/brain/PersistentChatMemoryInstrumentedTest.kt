package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentChatMemoryInstrumentedTest {
    private fun withIsolatedMemory(block: (Context, PersistentChatMemoryStorageConfig) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val storage = PersistentChatMemoryStorageConfig(
            preferenceName = "shraddha_test_chat_memory_$suffix",
            secureVaultPreferenceName = "shraddha_test_secure_memory_$suffix",
            secureVaultKeyAlias = "shraddha_test_chat_memory_aes_$suffix"
        )
        try {
            block(context, storage)
        } finally {
            runCatching { PersistentChatMemory.setEnabled(context, false, storage) }
            context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences(storage.secureVaultPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(storage.secureVaultKeyAlias)
                }
            }
        }
    }

    @Test
    fun credentialAndLongNumberTurnsAreNotPersisted() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        PersistentChatMemory.record(context, "User", "My password is secret123", storage).getOrThrow()
        PersistentChatMemory.record(context, "User", "My phone number is 9876543210", storage).getOrThrow()
        assertNull(PersistentChatMemory.recap(context, storage))
    }

    @Test
    fun disablingMemoryDeletesTheEncryptedRecapInsteadOfOnlyHidingIt() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        PersistentChatMemory.record(context, "User", "Remember this temporary test turn", storage).getOrThrow()
        assertNotNull(PersistentChatMemory.recap(context, storage))
        PersistentChatMemory.setEnabled(context, false, storage)
        assertNull(PersistentChatMemory.recap(context, storage))
        PersistentChatMemory.setEnabled(context, true, storage)
        assertNull(PersistentChatMemory.recap(context, storage))
    }

    @Test
    fun marathiFinancialDataIsNotPersistedAndCannotBeRestored() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        PersistentChatMemory.record(context, "User", "बँक खाते 123456789012", storage).getOrThrow()
        PersistentChatMemory.record(context, "User", "पेमेंट PIN 1234", storage).getOrThrow()
        assertNull(PersistentChatMemory.recap(context, storage))
        assertTrue(PersistentChatMemory.restore(context, "User: बँक खाते 123456789012", storage).isFailure)
        assertNull(PersistentChatMemory.recap(context, storage))
    }
}
