package `in`.shraddha.ai.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HomeAssistantGatewayValidationTest {
    @Test
    fun normalizesHttpsOriginsAndPreservesConfiguredPort() {
        assertEquals(
            "https://ha.example.com:8123",
            HomeAssistantGateway.normalizeBaseUrl("HTTPS://HA.Example.Com:8123/")
        )
    }

    @Test
    fun rejectsMalformedOrCredentialBearingOrigins() {
        listOf(
            "http://ha.example.com",
            "https://user:pass@ha.example.com",
            "https://ha.example.com:",
            "https://ha.example.com/path",
            "https://ha.example.com/?token=secret",
            "https://ha.example.com/#fragment",
            "https://ha.example.com\u202E.evil"
        ).forEach { value ->
            try {
                HomeAssistantGateway.normalizeBaseUrl(value)
                fail("Expected invalid Home Assistant origin to be rejected: $value")
            } catch (_: Exception) {
                // Expected validation failure.
            }
        }
    }

    @Test
    fun websocketJsonDepthGateRejectsDeepOrMalformedFrames() {
        assertTrue(HomeAssistantGateway.hasSafeJsonNesting("""{"result":[1,2,{"name":"lamp {west}"}]}"""))
        assertFalse(HomeAssistantGateway.hasSafeJsonNesting("{".repeat(40) + "}".repeat(40)))
        assertFalse(HomeAssistantGateway.hasSafeJsonNesting("""{"broken":"unterminated}"""))
    }

    @Test
    fun accessTokensRejectWhitespaceAndUnicodeControls() {
        listOf(
            " token-with-leading-space",
            "token-with-trailing-space ",
            "token-with\nnewline",
            "token-with\u202E-bidi"
        ).forEach { value ->
            try {
                HomeAssistantGateway.validateAccessToken(value)
                fail("Expected invalid Home Assistant token to be rejected.")
            } catch (_: IllegalArgumentException) {
                // Expected validation failure.
            }
        }
        val valid = "0123456789abcdef0123456789abcdef"
        assertEquals(valid, HomeAssistantGateway.validateAccessToken(valid))
    }
}
