package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainBrainProviderGatewayTest {
    @Test fun transientHttpFailuresAllowFreeProviderRotation() {
        listOf("HTTP 429 rate limit", "HTTP 503 service unavailable", "network timeout", "connection reset").forEach {
            assertTrue(it, MainBrainProviderGateway.isTransientProviderFailure(it))
        }
    }

    @Test fun credentialConsentAndBudgetFailuresNeverRotateProviders() {
        listOf(
            "HTTP 400 malformed request",
            "HTTP 401 invalid API key",
            "HTTP 403 forbidden",
            "Online AI consent was revoked",
            "Monthly API budget blocked this request",
            "quota exhausted",
            "HTTP 429 RESOURCE_EXHAUSTED: exceeded your current quota",
            "insufficient_quota",
            "billing hard limit reached",
            "HTTP 402 payment required"
        ).forEach {
            assertFalse(it, MainBrainProviderGateway.isTransientProviderFailure(it))
        }
    }
}
