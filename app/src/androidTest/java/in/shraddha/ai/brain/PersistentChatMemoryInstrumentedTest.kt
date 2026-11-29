package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentChatMemoryInstrumentedTest {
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
