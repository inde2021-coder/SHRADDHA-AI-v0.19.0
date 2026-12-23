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
            "Alex: Action item: send the updated build tomorrow.\nSam: We agreed to use the shared adapter."
        )
        assertTrue(notes.actionItems.any { it.contains("Action item") })
        assertTrue(notes.decisions.any { it.contains("agreed") })
    }

    @Test fun extractsHindiActionItemsAndDecisions() {
        val notes = MeetingScribe.process(
            "अमित: कार्य: रिपोर्ट शुक्रवार तक भेजनी है।\\nसीमा: निर्णय: साझा adapter का उपयोग तय किया।"
        )
        assertTrue(notes.actionItems.any { it.contains("कार्य") })
        assertTrue(notes.decisions.any { it.contains("निर्णय") })
    }

    @Test fun handlesPlainTranscriptWithoutSpeakerLabels() {
        val notes = MeetingScribe.process("We will proceed with the review next week.")
        assertEquals(1, notes.turns.size)
        assertEquals(null, notes.turns.single().speaker)
        assertTrue(notes.actionItems.isNotEmpty())
    }

    @Test fun rejectsEmptyAndOversizedTranscripts() {
        listOf("", " ".repeat(100_001)).forEach { input ->
            try {
                MeetingScribe.process(input)
                throw AssertionError("Invalid transcript should be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
