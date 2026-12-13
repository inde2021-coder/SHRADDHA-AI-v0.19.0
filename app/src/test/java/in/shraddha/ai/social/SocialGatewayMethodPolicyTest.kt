package `in`.shraddha.ai.social

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialGatewayMethodPolicyTest {
    @Test
    fun readOnlySocialEndpointsRequireGet() {
        assertTrue(isAllowedSocialGatewayMethod("/api/social/schedule/list", methodGet = true))
        assertTrue(isAllowedSocialGatewayMethod("/api/social/x/oauth/status", methodGet = true))
        assertFalse(isAllowedSocialGatewayMethod("/api/social/schedule/list", methodGet = false))
        assertFalse(isAllowedSocialGatewayMethod("/api/social/x/oauth/status", methodGet = false))
    }

    @Test
    fun stateChangingSocialEndpointsRequirePost() {
        listOf(
            "/api/social/publish",
            "/api/social/schedule",
            "/api/social/schedule/cancel",
            "/api/social/x/oauth/start",
            "/api/social/x/oauth/disconnect"
        ).forEach { path ->
            assertTrue(isAllowedSocialGatewayMethod(path, methodGet = false))
            assertFalse(isAllowedSocialGatewayMethod(path, methodGet = true))
        }
    }

    @Test
    fun unknownEndpointsAreAlwaysRejected() {
        assertFalse(isAllowedSocialGatewayMethod("/api/social/admin/export", methodGet = true))
        assertFalse(isAllowedSocialGatewayMethod("/api/social/admin/export", methodGet = false))
        assertFalse(isAllowedSocialGatewayMethod("/api/social/x/oauth/status/extra", methodGet = true))
    }
}
