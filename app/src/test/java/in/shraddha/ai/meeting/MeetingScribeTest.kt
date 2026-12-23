package `in`.shraddha.ai.meeting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingScribeTest {
    @Test fun parsesSpeakerTurnsAndTimestamps() {
        val notes = MeetingScribe.process(
            "[00:12] Alex: We need to finish the design review.\n[00:24] Sam: Decision: use the shared adapter."
        )
        assertEquals(2, notes.turns.size)
        assertEquals("Alex", notes.turns[0].speaker)
        assertEquals("00:12", notes.turns[0].timestamp)
        assertEquals("Sam", notes.turns[1].speaker)
    }

    @Test fun extractsActionItemsAndDecisionsAsReviewableText() {
        val notes = MeetingScribe.process(
            "Action item: send the updated build tomorrow.\nDecision: use the shared adapter.\nAlex: I will test the release."
        )
        assertTrue(notes.actionItems.any { it.contains("Action item") })
        assertTrue(notes.actionItems.any { it.contains("I will") })
        assertTrue(notes.decisions.any { it.contains("Decision") })
    }

    @Test fun handlesPlainTranscriptWithoutSpeakerLabels() {
        val notes = MeetingScribe.process("We will proceed with the review next week.")
        assertEquals(1, notes.turns.size)
        assertEquals(null, notes.turns.single().speaker)
        assertTrue(notes.actionItems.isNotEmpty())
    }

    @Test fun rejectsEmptyAndOversizedTranscripts() {
        listOf("", " ".repeat(100_001)).forEach { input ->
            try { MeetingScribe.process(input); throw AssertionError("Invalid transcript should be rejected") }
            catch (_: IllegalArgumentException) { }
        }
    }
}
