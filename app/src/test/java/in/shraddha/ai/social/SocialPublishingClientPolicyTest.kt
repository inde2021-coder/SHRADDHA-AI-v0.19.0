package `in`.shraddha.ai.social

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SocialPublishingClientPolicyTest {
    private fun authorizationUrl(callback: String): String {
        val encodedCallback = java.net.URLEncoder.encode(callback, Charsets.UTF_8.name())
        return "https://x.com/i/oauth2/authorize" +
            "?response_type=code" +
            "&client_id=abcdefgh12345678" +
            "&redirect_uri=$encodedCallback" +
            "&scope=tweet.read%20tweet.write%20users.read%20media.write%20offline.access" +
            "&state=0123456789abcdefghijklmnopqrstuv" +
            "&code_challenge=0123456789abcdefghijklmnopqrstuvABCDEFGHijk" +
            "&code_challenge_method=S256"
    }

    @Test
    fun acceptsXAuthorizationOnlyWhenCallbackUsesTrustedGatewayOrigin() {
        val url = authorizationUrl("https://gateway.example.com/api/social/x/oauth/callback")
        assertEquals(url, validateXAuthorizationUrl(url, "https://gateway.example.com"))
    }

    @Test
    fun rejectsCallbackPathsThatDoNotMatchTheGatewayOAuthRoute() {
        listOf(
            "https://gateway.example.com/callback",
            "https://gateway.example.com/api/social/x/oauth/callback/extra",
            "https://gateway.example.com/api/social/x/oauth/callback?next=https://attacker.example"
        ).forEach { callback ->
            try {
                validateXAuthorizationUrl(authorizationUrl(callback), "https://gateway.example.com")
                fail("Unexpected callback path must be rejected: $callback")
            } catch (_: IllegalArgumentException) {
                // Expected exact callback path/query rejection.
            }
        }
    }

    @Test
    fun rejectsOAuthCallbackToAnUnrelatedPublicOrigin() {
        val url = authorizationUrl("https://attacker.example/callback")
        try {
            validateXAuthorizationUrl(url, "https://gateway.example.com")
            fail("OAuth callback must stay on the configured gateway origin.")
        } catch (_: IllegalArgumentException) {
            // Expected origin binding failure.
        }
    }
}
