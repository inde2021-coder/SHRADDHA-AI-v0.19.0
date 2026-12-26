package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainBrainProviderGatewayTest {
    @Test fun freeProviderOrderingStartsWithRequestedAndFiltersUnselectedOrUnknownProviders() {
        assertEquals(
            listOf("GROQ", "GEMINI"),
            MainBrainProviderGateway.orderFreeProviderCandidates(
                "groq", listOf("GEMINI", "GROQ", "GEMINI", "UNKNOWN")
            )
        )
    }

    @Test fun freeProviderFailoverRequiresTheCurrentProviderToBeExplicitlySelected() {
        assertTrue(
            MainBrainProviderGateway.orderFreeProviderCandidates("OPENAI", listOf("GROQ", "GEMINI")).isEmpty()
        )
        assertEquals(
            listOf("GROQ"),
            MainBrainProviderGateway.orderFreeProviderCandidates("GROQ", listOf("GROQ"))
        )
    }

    @Test fun failoverRemainsDisabledUnlessGlobalCurrentProviderIsSelected() {
        assertFalse(MainBrainProviderGateway.isCurrentProviderSelected("GEMINI", listOf("GROQ", "OPENAI")))
        assertTrue(MainBrainProviderGateway.isCurrentProviderSelected("gemini", listOf("GROQ", "GEMINI")))
        assertFalse(MainBrainProviderGateway.isCurrentProviderSelected("UNKNOWN", listOf("UNKNOWN", "GEMINI")))
    }

    @Test fun transientHttpFailuresAllowFreeProviderRotation() {
        listOf("HTTP 429 rate limit", "HTTP 503 service unavailable", "network timeout", "connection reset", "connection refused", "SocketTimeoutException", "EOFException", "HTTP 502 bad gateway", "gateway timeout", "UnknownHostException", "unable to resolve host", "temporary failure in name resolution").forEach {
            assertTrue(it, MainBrainProviderGateway.isTransientProviderFailure(it))
        }
    }

    @Test fun backgroundRetriesUseTheSameQuotaAwareTransientClassifier() {
        assertTrue(isRetryableProviderFailure(java.io.IOException("connection reset")))
        assertTrue(isRetryableProviderFailure(IllegalStateException("HTTP 503 service unavailable")))
        assertFalse(isRetryableProviderFailure(IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED quota exhausted")))
        assertFalse(isRetryableProviderFailure(IllegalStateException("HTTP 429 insufficient_quota billing hard limit")))
        assertFalse(isRetryableProviderFailure(IllegalStateException("HTTP 401 invalid API key")))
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
