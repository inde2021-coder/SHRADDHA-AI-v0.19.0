package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentChatMemoryInstrumentedTest {
    private fun withSavedMemoryState(block: (Context) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("nova_prefs", Context.MODE_PRIVATE)
        val vaultPrefs = context.getSharedPreferences("shraddha_secure_vault", Context.MODE_PRIVATE)
        val previousConsent = prefs.getBoolean("remember_conversations", false)
        val previousPending = prefs.getBoolean("conversation_memory_clear_pending", false)
        val previousCloudSharing = prefs.getBoolean("share_conversation_memory_with_cloud_ai", false)
        val previousPayload = vaultPrefs.getString("slot_memory", null)
        val previousLegacyPayload = vaultPrefs.getString("memory", null)
        try {
            block(context)
        } finally {
            if (previousPayload == null) vaultPrefs.edit().remove("slot_memory").commit()
            else vaultPrefs.edit().putString("slot_memory", previousPayload).commit()
            if (previousLegacyPayload == null) vaultPrefs.edit().remove("memory").commit()
            else vaultPrefs.edit().putString("memory", previousLegacyPayload).commit()
            prefs.edit()
                .putBoolean("remember_conversations", previousConsent)
                .putBoolean("conversation_memory_clear_pending", previousPending)
                .putBoolean("share_conversation_memory_with_cloud_ai", previousCloudSharing)
                .commit()
        }
    }

    @Test
    fun credentialAndLongNumberTurnsAreNotPersisted() = withSavedMemoryState { context ->
        PersistentChatMemory.setEnabled(context, false)
        PersistentChatMemory.setEnabled(context, true)
        PersistentChatMemory.record(context, "User", "My password is secret123").getOrThrow()
        PersistentChatMemory.record(context, "User", "My phone number is 9876543210").getOrThrow()
        assertNull(PersistentChatMemory.recap(context))
    }

    @Test
    fun disablingMemoryDeletesTheEncryptedRecapInsteadOfOnlyHidingIt() = withSavedMemoryState { context ->
        PersistentChatMemory.setEnabled(context, false)
        PersistentChatMemory.setEnabled(context, true)
        PersistentChatMemory.record(context, "User", "Remember this temporary test turn").getOrThrow()
        assertNotNull(PersistentChatMemory.recap(context))
        PersistentChatMemory.setEnabled(context, false)
        assertNull(PersistentChatMemory.recap(context))
        PersistentChatMemory.setEnabled(context, true)
        assertNull(PersistentChatMemory.recap(context))
    }

    @Test
    fun marathiFinancialDataIsNotPersistedAndCannotBeRestored() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            PersistentChatMemory.setEnabled(context, false)
            PersistentChatMemory.setEnabled(context, true)
            PersistentChatMemory.record(context, "User", "बँक खाते 123456789012").getOrThrow()
            PersistentChatMemory.record(context, "User", "पेमेंट PIN 1234").getOrThrow()
            assertNull(PersistentChatMemory.recap(context))
            assertTrue(PersistentChatMemory.restore(context, "User: बँक खाते 123456789012").isFailure)
            assertNull(PersistentChatMemory.recap(context))
        } finally {
            PersistentChatMemory.setEnabled(context, false)
        }
    }
}
