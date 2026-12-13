package `in`.shraddha.ai.link

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class DeviceLinkManagerPolicyTest {
    @Test
    fun normalizesCanonicalHttpsRelayOriginsAndAllowsExplicitCustomPorts() {
        assertEquals(
            "https://relay.example.com:8443",
            normalizeRelayBaseUrl("HTTPS://Relay.Example.Com:8443/")
        )
        assertEquals(
            "https://192.168.1.5:9443",
            normalizeRelayBaseUrl("https://192.168.1.5:9443")
        )
    }

    @Test
    fun rejectsMalformedOrCredentialBearingRelayUrls() {
        listOf(
            "http://relay.example.com",
            "https://user:pass@relay.example.com",
            "https://relay.example.com/path",
            "https://relay.example.com/?token=secret",
            "https://relay.example.com/#fragment",
            "https://relay.example.com:",
            "https://relay.example.com:0",
            "https://relay.example.com:65536",
            "https://relay.example.com:08443",
            "https://relay\\u202E.example.com",
            "https://relay.example.com\\\\path"
        ).forEach { value ->
            try {
                normalizeRelayBaseUrl(value)
                fail("Expected invalid relay origin to be rejected: $value")
            } catch (_: Exception) {
                // Expected validation failure.
            }
        }
    }
}
