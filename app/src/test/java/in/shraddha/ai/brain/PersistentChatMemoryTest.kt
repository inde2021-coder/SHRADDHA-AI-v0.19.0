package `in`.shraddha.ai.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentChatMemoryTest {
    @Test fun recapKeepsOnlyTwelveMostRecentTurns() {
        var recap = ""
        repeat(15) { recap = PersistentChatMemory.mergeRecap(recap, "User", "turn-$it") }
        val lines = recap.lines()
        assertEquals(12, lines.size)
        assertFalse(recap.contains("turn-2"))
        assertTrue(recap.contains("turn-3"))
        assertTrue(recap.contains("turn-14"))
    }

    @Test fun recapTruncatesEachTurnAndCapsTotalPayload() {
        val recap = PersistentChatMemory.mergeRecap("", "Assistant", "x".repeat(4_000))
        assertEquals(1_000, recap.substringAfter(": ").length)
        var many = ""
        repeat(12) { many = PersistentChatMemory.mergeRecap(many, "User", "y".repeat(1_000)) }
        assertTrue(many.length <= 12_000)
    }

    @Test fun recapPreservesRoleAndSanitizesWhitespace() {
        val recap = PersistentChatMemory.mergeRecap("User: hello", "Assistant", "  answer  \n line  ")
        assertEquals("User: hello\nAssistant: answer line", recap)
    }

    @Test fun recapRejectsEmailAddressesAndDeceptiveUnicodeControls() {
        listOf(
            "User: contact asha@example.com",
            "User: hidden\\u202Etext",
            "User: hidden\\u0000text"
        ).forEach { value ->
            try {
                PersistentChatMemory.validateRestoredRecap(value)
                throw AssertionError("Unsafe restored recap should be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun recapDoesNotAppendAnImmediatelyRepeatedTurn() {
        val first = PersistentChatMemory.mergeRecap("", "User", "same request")
        val retried = PersistentChatMemory.mergeRecap(first, "User", "same request")
        assertEquals(first, retried)
        val withAnswer = PersistentChatMemory.mergeRecap(retried, "Assistant", "answer")
        val nextTurn = PersistentChatMemory.mergeRecap(withAnswer, "User", "same request")
        assertEquals(3, nextTurn.lines().size)
    }

    @Test fun restoredRecapIsBoundedAndRejectsSensitiveContent() {
        assertEquals("User: hello", PersistentChatMemory.validateRestoredRecap("  User: hello  "))
        listOf("", "x".repeat(12_001), "User: my password is secret", "User: card 12345678").forEach { value ->
            try {
                PersistentChatMemory.validateRestoredRecap(value)
                throw AssertionError("Unsafe restored recap should be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }
}

class LocalKnowledgeBaseTest {
    @Test fun ranksExactPhraseAbovePartialMatches() {
        val notes = "Customer likes tea and snacks.\nThe customer prefers tea every morning."
        val hits = LocalKnowledgeBase.search(notes, "prefers tea")
        assertEquals(2, hits.size)
        assertTrue(hits.first().text.contains("prefers tea"))
    }

    @Test fun searchesHindiAndIgnoresCommonStopWords() {
        val hits = LocalKnowledgeBase.search(
            "मुझे सुबह चाय पसंद है।\nमेरा काम शाम को पूरा होता है।",
            "मुझे चाय"
        )
        assertEquals(1, hits.size)
        assertTrue(hits.first().text.contains("चाय"))
        assertEquals(listOf("चाय"), hits.first().matchedTerms)
    }

    @Test fun removesDuplicatePassagesAndBoundsResultCount() {
        val hits = LocalKnowledgeBase.search(
            "Remember the meeting time.\nRemember the meeting time.\nRemember the project deadline.",
            "meeting project deadline",
            1
        )
        assertEquals(1, hits.size)
    }

    @Test fun blankQueriesAndZeroLimitReturnNoResults() {
        assertTrue(LocalKnowledgeBase.search("Some useful note", "   ").isEmpty())
        assertTrue(LocalKnowledgeBase.search("Some useful note", "useful", 0).isEmpty())
    }
}
