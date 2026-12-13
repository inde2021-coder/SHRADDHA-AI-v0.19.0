package `in`.shraddha.ai.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOcrPolicyTest {
    @Test fun acceptsOnlyValidBoundedBitmaps() {
        assertTrue(ScreenOcrPolicy.acceptsBitmap(4000, 3000, false))
        assertFalse(ScreenOcrPolicy.acceptsBitmap(5000, 3000, false))
        assertFalse(ScreenOcrPolicy.acceptsBitmap(0, 100, false))
        assertFalse(ScreenOcrPolicy.acceptsBitmap(100, 100, true))
    }

    @Test fun redactsShortStandaloneVerificationCodesEvenWithoutNearbyLabels() {
        assertTrue(ScreenOcrPolicy.containsSensitiveDigits("482913"))
        assertTrue(ScreenOcrPolicy.containsSensitiveDigits("OTP: 482913"))
        assertTrue(ScreenOcrPolicy.containsSensitiveDigits("123456789012"))
        assertFalse(ScreenOcrPolicy.containsSensitiveDigits("2026"))
        assertFalse(ScreenOcrPolicy.containsSensitiveDigits("hello world"))
    }

    @Test fun requiresBothLanguageRecognizersToSucceed() {
        assertTrue(ScreenOcrPolicy.allRecognizersSucceeded(listOf(true, true)))
        assertFalse(ScreenOcrPolicy.allRecognizersSucceeded(listOf(true, false)))
        assertFalse(ScreenOcrPolicy.allRecognizersSucceeded(listOf(false, true)))
        assertFalse(ScreenOcrPolicy.allRecognizersSucceeded(listOf(true)))
        assertFalse(ScreenOcrPolicy.allRecognizersSucceeded(emptyList()))
    }

    @Test fun limitsOcrLinesAndTextLength() {
        assertTrue(ScreenOcrPolicy.canAppendLine(0))
        assertTrue(ScreenOcrPolicy.canAppendLine(99))
        assertFalse(ScreenOcrPolicy.canAppendLine(100))
        assertEquals(120, ScreenOcrPolicy.visibleText("x".repeat(200), false).length)
        assertEquals("संवेदनशील अंक छिपाए गए", ScreenOcrPolicy.visibleText("123456789012", true))
    }
}
