package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryStoreInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun conversation(updatedAt: Long, text: String) = ChatHistoryConversation(
        id = "conversation-1234",
        title = "Conversation",
        preview = text,
        updatedAt = updatedAt,
        messages = listOf(
            ChatHistoryMessage("user-message", "Question", true, timestamp = updatedAt),
            ChatHistoryMessage("assistant-message", text, false, timestamp = updatedAt)
        )
    )

    @Test
    fun olderLateSnapshotCannotReplaceNewerTranscript() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            store.save(conversation(2_000L, "newest reply")).getOrThrow()
            store.save(conversation(1_000L, "late older reply")).getOrThrow()

            val saved = store.load(id).getOrThrow()
            assertEquals("newest reply", saved?.preview)
            assertEquals("newest reply", saved?.messages?.last()?.text)
        } finally {
            store.delete(id)
        }
    }

    @Test
    fun newerSnapshotStillUpdatesExistingConversation() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            store.save(conversation(1_000L, "first reply")).getOrThrow()
            store.save(conversation(3_000L, "latest reply")).getOrThrow()

            val saved = store.load(id).getOrThrow()
            assertEquals("latest reply", saved?.preview)
            assertTrue((saved?.updatedAt ?: 0L) >= 3_000L)
        } finally {
            store.delete(id)
        }
    }
}
