package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalActionRateLimitPolicyTest {
    @Test
    fun allowsFiveExternalActionsPerPackageWithinOneMinute() {
        ExternalActionRateLimitPolicy.clearForTests()
        repeat(5) { index ->
            assertTrue(
                ExternalActionRateLimitPolicy.tryAcquire(
                    "com.whatsapp",
                    OperatorActionType.CLICK_TEXT,
                    "Send",
                    1_000L + index
                ).allowed
            )
        }
        val limited = ExternalActionRateLimitPolicy.tryAcquire(
            "com.whatsapp",
            OperatorActionType.CLICK_TEXT,
            "Send",
            1_010L
        )
        assertFalse(limited.allowed)
        assertTrue(limited.retryAfterMillis > 0L)
    }

    @Test
    fun expiresOldActionsAndSeparatesApps() {
        ExternalActionRateLimitPolicy.clearForTests()
        repeat(5) { index ->
            ExternalActionRateLimitPolicy.tryAcquire(
                "com.instagram.android",
                OperatorActionType.CLICK_TEXT,
                "Like",
                10_000L + index
            )
        }
        assertTrue(
            ExternalActionRateLimitPolicy.tryAcquire(
                "com.instagram.android",
                OperatorActionType.CLICK_TEXT,
                "Like",
                70_001L
            ).allowed
        )
        assertTrue(
            ExternalActionRateLimitPolicy.tryAcquire(
                "com.whatsapp",
                OperatorActionType.CLICK_TEXT,
                "Send",
                10_005L
            ).allowed
        )
    }

    @Test
    fun nonExternalActionsDoNotConsumeRateLimitBudget() {
        ExternalActionRateLimitPolicy.clearForTests()
        repeat(8) { index ->
            assertTrue(
                ExternalActionRateLimitPolicy.tryAcquire(
                    "com.whatsapp",
                    OperatorActionType.CLICK_TEXT,
                    "Open chat",
                    2_000L + index
                ).allowed
            )
            assertTrue(
                ExternalActionRateLimitPolicy.tryAcquire(
                    "com.whatsapp",
                    OperatorActionType.TYPE_TEXT,
                    "Message",
                    2_000L + index
                ).allowed
            )
        }
    }
}
