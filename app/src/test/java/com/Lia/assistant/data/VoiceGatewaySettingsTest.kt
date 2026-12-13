package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class VoiceGatewaySettingsTest {
    @Test
    fun canonicalizesPublicHttpsOrigin() {
        assertEquals(
            "https://relay.example.com",
            VoiceGatewaySettings.validateBaseUrl("HTTPS://Relay.Example.Com:443/")
        )
    }

    @Test
    fun rejectsLocalAndAmbiguousHosts() {
        listOf(
            "https://localhost",
            "https://device.local",
            "https://gateway.internal",
            "https://router",
            "https://127.0.0.1",
            "https://2130706433",
            "https://example.com:"
        ).forEach { value ->
            assertRejected(value)
        }
    }

    @Test
    fun rejectsCredentialForwardingToNonstandardOrigins() {
        listOf(
            "http://relay.example.com",
            "https://user:pass@relay.example.com",
            "https://relay.example.com:8443",
            "https://relay.example.com/path",
            "https://relay.example.com/?token=secret",
            "https://relay.example.com/#fragment",
            "https://relay.example.com\\u202E.evil"
        ).forEach { value ->
            assertRejected(value)
        }
    }

    private fun assertRejected(value: String) {
        try {
            VoiceGatewaySettings.validateBaseUrl(value)
            fail("Expected invalid gateway origin to be rejected: $value")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        }
    }
}
