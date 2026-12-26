package `in`.shraddha.ai.meeting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingScribeTest {
    @Test fun parsesSpeakerTurnsAndTimestampsAcrossActualLines() {
        val notes = MeetingScribe.process(
            "[00:12] Alex: We need to finish the design review.\n[00:24] Sam: Decision: use the shared adapter."
        )
        assertEquals(2, notes.turns.size)
        assertEquals("Alex", notes.turns[0].speaker)
        assertEquals("00:12", notes.turns[0].timestamp)
        assertEquals("Sam", notes.turns[1].speaker)
    }

    @Test fun extractsExplicitActionAndDecisionMarkersWithoutTreatingThemAsSpeakers() {
        val notes = MeetingScribe.process(
            "ACTION: send the updated build tomorrow.\nDECISION: use the shared adapter.\nQUESTION: who owns deployment?\n[00:35] ACTION: verify the release build."
        )
        assertEquals(4, notes.turns.size)
        assertNull(notes.turns[0].speaker)
        assertTrue(notes.actionItems.any { it.contains("ACTION:") })
        assertTrue(notes.actionItems.any { it.contains("verify the release build") })
        assertEquals("00:35", notes.turns.last().timestamp)
        assertTrue(notes.decisions.any { it.contains("DECISION:") })
    }

    @Test fun extractsHindiActionItemsAndDecisions() {
        val notes = MeetingScribe.process(
            "अमित: कार्य: रिपोर्ट शुक्रवार तक भेजनी है।\nसीमा: निर्णय: साझा adapter का उपयोग तय किया।"
        )
        assertEquals(2, notes.turns.size)
        assertTrue(notes.actionItems.any { it.contains("कार्य") || it.contains("भेजनी है") })
        assertTrue(notes.decisions.any { it.contains("निर्णय") || it.contains("तय किया") })
    }

    @Test fun handlesPlainTranscriptWithoutSpeakerLabels() {
        val notes = MeetingScribe.process("We will proceed with the review next week.")
        assertEquals(1, notes.turns.size)
        assertNull(notes.turns.single().speaker)
        assertTrue(notes.actionItems.isNotEmpty())
    }

    @Test fun keepsQuestionMarkerInTranscriptText() {
        val notes = MeetingScribe.process("QUESTION: who owns deployment?")
        assertNull(notes.turns.single().speaker)
        assertTrue(notes.turns.single().text.startsWith("QUESTION:"))
    }

    @Test fun rejectsEmptyAndOversizedTranscripts() {
        listOf("", " ", "x".repeat(100_001)).forEach { input ->
            try {
                MeetingScribe.process(input)
                throw AssertionError("Invalid transcript should be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
