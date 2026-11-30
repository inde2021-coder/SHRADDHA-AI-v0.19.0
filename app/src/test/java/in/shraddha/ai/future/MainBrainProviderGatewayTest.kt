package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainBrainProviderGatewayTest {
    @Test fun transientHttpFailuresAllowFreeProviderRotation() {
        listOf("HTTP 429 rate limit", "HTTP 503 service unavailable", "network timeout", "connection reset", "connection refused", "SocketTimeoutException", "EOFException", "HTTP 502 bad gateway", "gateway timeout", "UnknownHostException", "unable to resolve host", "temporary failure in name resolution").forEach {
            assertTrue(it, MainBrainProviderGateway.isTransientProviderFailure(it))
        }
    }

    @Test fun credentialConsentAndBudgetFailuresNeverRotateProviders() {
        listOf(
            "HTTP 400 malformed request",
            "HTTP 401 invalid API key",
            "API key not valid",
            "HTTP 403 forbidden",
            "permission denied",
            "HTTP 400 invalid_argument",
            "Online AI consent was revoked",
            "Monthly API budget blocked this request",
            "quota exhausted",
            "HTTP 429 RESOURCE_EXHAUSTED: exceeded your current quota",
            "HTTP 429 quota limit reached",
            "insufficient_quota",
            "billing hard limit reached",
            "HTTP 402 payment required"
        ).forEach {
            assertFalse(it, MainBrainProviderGateway.isTransientProviderFailure(it))
        }
    }
}
