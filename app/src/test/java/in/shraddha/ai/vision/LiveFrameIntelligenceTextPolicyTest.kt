package `in`.shraddha.ai.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun preservesOrdinaryMultilineIndicTextAndCapsOutput() {
        assertEquals(
            "पहली पंक्ति\nदूसरी पंक्ति 👩‍💻",
            sanitizeVisionText("पहली पंक्ति\nदूसरी पंक्ति 👩‍💻", 100)
        )
        assertEquals("12345", sanitizeVisionText("123456789", 5))
    }
}
