package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundCouncilRetryPolicyTest {
    @Test fun permitsExactlyThreeDurableClaims() {
        assertTrue(BackgroundCouncilRetryPolicy.mayStart(1))
        assertTrue(BackgroundCouncilRetryPolicy.mayStart(2))
        assertTrue(BackgroundCouncilRetryPolicy.mayStart(3))
        assertFalse(BackgroundCouncilRetryPolicy.mayStart(0))
        assertFalse(BackgroundCouncilRetryPolicy.mayStart(4))
    }

    @Test fun retriesOnlyBeforeTheFinalAllowedClaim() {
        assertTrue(BackgroundCouncilRetryPolicy.mayRetry(1))
        assertTrue(BackgroundCouncilRetryPolicy.mayRetry(2))
        assertFalse(BackgroundCouncilRetryPolicy.mayRetry(0))
        assertFalse(BackgroundCouncilRetryPolicy.mayRetry(3))
        assertFalse(BackgroundCouncilRetryPolicy.mayRetry(4))
    }

    @Test fun processRecoveryNeverSchedulesAnExhaustedTask() {
        assertTrue(BackgroundCouncilRetryPolicy.mayRecover(0))
        assertTrue(BackgroundCouncilRetryPolicy.mayRecover(1))
        assertTrue(BackgroundCouncilRetryPolicy.mayRecover(2))
        assertFalse(BackgroundCouncilRetryPolicy.mayRecover(3))
        assertFalse(BackgroundCouncilRetryPolicy.mayRecover(4))
    }
}
