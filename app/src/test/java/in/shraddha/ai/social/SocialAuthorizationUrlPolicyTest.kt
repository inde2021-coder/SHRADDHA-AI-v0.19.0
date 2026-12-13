package `in`.shraddha.ai.social

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SocialAuthorizationUrlPolicyTest {
    private val expectedGatewayBaseUrl = "https://app.example.com"
    private val validUrl = "https://twitter.com/i/oauth2/authorize" +
        "?response_type=code" +
        "&client_id=client_123456" +
        "&redirect_uri=https%3A%2F%2Fapp.example.com%2Fapi%2Fsocial%2Fx%2Foauth%2Fcallback" +
        "&scope=tweet.read%20tweet.write%20users.read%20media.write%20offline.access" +
        "&state=" + "s".repeat(43) +
        "&code_challenge=" + "c".repeat(43) +
        "&code_challenge_method=S256"

    @Test
    fun acceptsExpectedXAuthorizationCodePkceUrl() {
        assertEquals(validUrl, validateXAuthorizationUrl(validUrl, expectedGatewayBaseUrl))
    }

    @Test
    fun acceptsOnlyPrintableBoundedSocialGatewaySessions() {
        val valid = "A".repeat(64)
        assertEquals(valid, validateSocialGatewayToken(valid))
        listOf("", "short", "token with spaces", "token\nwith-line-break", "token\u202Ehidden", "x".repeat(513))
            .forEach { value ->
                try {
                    validateSocialGatewayToken(value)
                    fail("Expected invalid social gateway session to be rejected.")
                } catch (_: IllegalArgumentException) {
                    // Expected validation failure.
                }
            }
    }

    @Test
    fun rejectsWrongOriginPathAndDuplicatedOrUnexpectedParameters() {
        val cases = listOf(
            validUrl.replace("twitter.com", "twitter.com.evil.example"),
            validUrl.replace("/i/oauth2/authorize", "/other"),
            validUrl + "&access_token=secret",
            validUrl + "&state=" + "x".repeat(43),
            validUrl.replace("code_challenge_method=S256", "code_challenge_method=plain"),
            validUrl.replace("https://twitter.com", "https://user@twitter.com"),
            validUrl.replace("https://twitter.com", "https://twitter.com:8443"),
            validUrl.replace("app.example.com", "localhost"),
            validUrl.replace("app.example.com", "127.0.0.1"),
            validUrl.replace("tweet.read%20tweet.write%20users.read%20media.write%20offline.access", "tweet.read%20tweet.write")
        )
        cases.forEach { value ->
            try {
                validateXAuthorizationUrl(value, expectedGatewayBaseUrl)
                fail("Expected untrusted X authorization URL to be rejected.")
            } catch (_: Exception) {
                // Expected validation failure.
            }
        }
    }
}
