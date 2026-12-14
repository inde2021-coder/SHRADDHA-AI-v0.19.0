package `in`.shraddha.ai.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveFrameIntelligenceTextPolicyTest {
    @Test
    fun stripsHiddenDirectionAndControlCharactersFromOcrAndTranslation() {
        val safe = sanitizeVisionText("पहला\u202Eदूसरा\u0000 तीसरा\u200B", 100)
        assertEquals("पहलादूसरा तीसरा", safe)
        assertFalse(safe.any {
            Character.getType(it.code) == Character.FORMAT.toInt() && it.code !in setOf(0x200C, 0x200D)
        })
        assertFalse(safe.any { it.isISOControl() })
    }

    @Test
    fun keepsSuccessfulVisionResultsWhenOneRecognizerFails() {
        val result = LiveFrameIntelligence.combineTaskResults(
            latinText = "Hello sign",
            devanagariText = null,
            objects = listOf("person#7"),
            trackingIds = listOf(7),
            successfulTaskCount = 2,
            failure = IllegalStateException("Devanagari model unavailable")
        )
        assertTrue(result.isSuccess)
        val observation = result.getOrThrow()
        assertEquals("Hello sign", observation.subtitles)
        assertEquals(listOf("person#7"), observation.objects)
        assertEquals(listOf(7), observation.trackingIds)
    }

    @Test
    fun failsOnlyWhenEveryVisionTaskFails() {
        val result = LiveFrameIntelligence.combineTaskResults(
            latinText = null,
            devanagariText = null,
            objects = null,
            trackingIds = null,
            successfulTaskCount = 0,
            failure = IllegalStateException("All models unavailable")
        )
        assertTrue(result.isFailure)
    }

    @Test
    fun preservesOrdinaryMultilineIndicTextAndCapsOutput() {
        assertEquals(
            "पहली पंक्ति\nदूसरी पंक्ति 👩‍💻",
            sanitizeVisionText("पहली पंक्ति\nदूसरी पंक्ति 👩‍💻", 100)
        )
        assertEquals("12345", sanitizeVisionText("123456789", 5))
    }
}
