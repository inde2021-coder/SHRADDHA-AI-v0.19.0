package `in`.shraddha.ai.future

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundAgentRetryPolicyTest {
    @Test fun networkAndTransientProviderFailuresAreRetryable() {
        assertTrue(isRetryableProviderFailure(IOException("connection reset")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("HTTP 408 request timeout")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("HTTP 425 too early")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("HTTP 429 rate limit")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("HTTP 503 temporarily unavailable")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("request timed out")))
    }

    @Test fun validationAndPolicyFailuresAreNotRetryable() {
        assertFalse(isRetryableProviderFailure(IllegalArgumentException("unsupported provider")))
        assertFalse(isRetryableProviderFailure(SecurityException("user consent required")))
        assertFalse(isRetryableProviderFailure(IllegalStateException("invalid response schema")))
    }
}
