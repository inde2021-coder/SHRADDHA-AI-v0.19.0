package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentChatMemoryInstrumentedTest {
    @Test
    fun credentialAndLongNumberTurnsAreNotPersisted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            PersistentChatMemory.setEnabled(context, false)
            PersistentChatMemory.setEnabled(context, true)
            PersistentChatMemory.record(context, "User", "My password is secret123").getOrThrow()
            PersistentChatMemory.record(context, "User", "My phone number is 9876543210").getOrThrow()
            assertNull(PersistentChatMemory.recap(context))
        } finally {
            PersistentChatMemory.setEnabled(context, false)
        }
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

    @Test
    fun disablingMemoryDeletesTheEncryptedRecapInsteadOfOnlyHidingIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            PersistentChatMemory.setEnabled(context, true)
            PersistentChatMemory.record(context, "User", "Remember this temporary test turn").getOrThrow()
            assertNotNull(PersistentChatMemory.recap(context))
            PersistentChatMemory.setEnabled(context, false)
            assertNull(PersistentChatMemory.recap(context))
            PersistentChatMemory.setEnabled(context, true)
            assertNull(PersistentChatMemory.recap(context))
        } finally {
            PersistentChatMemory.setEnabled(context, false)
        }
    }
}
