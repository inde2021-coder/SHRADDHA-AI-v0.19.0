package `in`.shraddha.ai.link

import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionReconnectPolicyTest {
    @Test fun reconnectDelayUsesBoundedExponentialBackoff() {
        assertEquals(1, CompanionReconnectPolicy.delaySeconds(0))
        assertEquals(2, CompanionReconnectPolicy.delaySeconds(1))
        assertEquals(4, CompanionReconnectPolicy.delaySeconds(2))
        assertEquals(8, CompanionReconnectPolicy.delaySeconds(3))
        assertEquals(16, CompanionReconnectPolicy.delaySeconds(4))
        assertEquals(32, CompanionReconnectPolicy.delaySeconds(5))
        assertEquals(60, CompanionReconnectPolicy.delaySeconds(6))
        assertEquals(60, CompanionReconnectPolicy.delaySeconds(100))
    }

    @Test fun retryCounterIsBounded() {
        assertEquals(1, CompanionReconnectPolicy.nextAttempt(0))
        assertEquals(6, CompanionReconnectPolicy.nextAttempt(5))
        assertEquals(6, CompanionReconnectPolicy.nextAttempt(6))
    }
}
