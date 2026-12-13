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
    fun conflictingSnapshotsWithSameMillisecondCannotEraseSavedMessages() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            store.save(conversation(4_000L, "saved reply")).getOrThrow()
            val result = store.save(conversation(4_000L, "stale competing reply"))

            assertTrue(result.isFailure)
            assertEquals("saved reply", store.load(id).getOrThrow()?.messages?.last()?.text)
        } finally {
            store.delete(id)
        }
    }

    @Test
    fun sameTimestampAppendOnlySnapshotCanStillAddMessage() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            val first = conversation(5_000L, "first reply")
            store.save(first).getOrThrow()
            val appended = first.copy(
                preview = "follow-up reply",
                messages = first.messages + ChatHistoryMessage(
                    "follow-up-message", "follow-up reply", false, timestamp = 5_000L
                )
            )
            store.save(appended).getOrThrow()

            assertEquals(3, store.load(id).getOrThrow()?.messages?.size)
            assertEquals("follow-up reply", store.load(id).getOrThrow()?.messages?.last()?.text)
        } finally {
            store.delete(id)
        }
    }

    @Test
    fun rejectsHiddenControlsInConversationMetadataAndMessages() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            assertTrue(store.save(conversation(6_000L, "hidden\u202Etext")).isFailure)
            assertTrue(store.save(conversation(6_000L, "bad\u0000message")).isFailure)
            assertTrue(store.save(conversation(6_000L, "line one\nline two")).isSuccess)
            val badTitle = conversation(7_000L, "safe").copy(title = "Chat\u200Btitle")
            assertTrue(store.save(badTitle).isFailure)
            assertEquals("line one\nline two", store.load(id).getOrThrow()?.preview)
        } finally {
            store.delete(id)
        }
    }

    @Test
    fun oversizedEscapedTranscriptFailsWithoutTruncatingExistingHistory() {
        val store = ChatHistoryStore(context)
        val id = "conversation-1234"
        try {
            store.delete(id).getOrThrow()
            store.save(conversation(8_000L, "previously saved complete reply")).getOrThrow()
            val oversized = conversation(9_000L, "large transcript").copy(
                messages = List(100) { index ->
                    ChatHistoryMessage("message_$index", "\\n".repeat(800), true, timestamp = 9_000L + index)
                }
            )

            assertTrue(store.save(oversized).isFailure)
            assertEquals("previously saved complete reply", store.load(id).getOrThrow()?.messages?.last()?.text)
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
