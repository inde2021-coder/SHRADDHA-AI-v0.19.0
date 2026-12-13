package `in`.shraddha.ai.vision

import org.junit.Assert.assertEquals
import org.junit.Test

class VisualContextSharingPolicyTest {
    @Test fun allThreeConsentsAndActiveSessionAreRequired() {
        assertEquals("", VisualContextSharingPolicy.approvedObservation(false, true, true, "scene"))
        assertEquals("", VisualContextSharingPolicy.approvedObservation(true, false, true, "scene"))
        assertEquals("", VisualContextSharingPolicy.approvedObservation(true, true, false, "scene"))
        assertEquals("scene", VisualContextSharingPolicy.approvedObservation(true, true, true, "scene"))
    }

    @Test fun blankObservationIsNotAddedToPrompt() {
        assertEquals("", VisualContextSharingPolicy.approvedObservation(true, true, true, "  \n "))
    }

    @Test fun observationIsTrimmedAndBounded() {
        val raw = "  " + "x".repeat(2_000) + "  "
        val result = VisualContextSharingPolicy.approvedObservation(true, true, true, raw)
        assertEquals(1_200, result.length)
        assertEquals("x", result.take(1))
    }
}
