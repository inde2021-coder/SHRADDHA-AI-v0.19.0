package `in`.shraddha.ai.brain

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MqttHomeAssistantBridgeValidationTest {
    @Test
    fun validatesTlsOriginAndStoredCredentialsBeforeReplacingConfiguration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = MqttHomeAssistantBridge(context)
        try {
            assertTrue(
                bridge.saveConfig(
                    "ssl://broker.example.com:8883",
                    "mqtt-user",
                    "Password123",
                    "homeassistant"
                ).isSuccess
            )
            val saved = bridge.loadConfig().getOrThrow()
            assertEquals("ssl://broker.example.com:8883", saved?.brokerUrl)
            assertEquals("mqtt-user", saved?.username)

            assertTrue(bridge.saveConfig("tcp://broker.example.com:1883", "mqtt-user", "Password123", "homeassistant").isFailure)
            assertTrue(bridge.saveConfig("ssl://broker.example.com:", "mqtt-user", "Password123", "homeassistant").isFailure)
            assertTrue(bridge.saveConfig("ssl://broker.example.com:8883", "mqtt\u202Euser", "Password123", "homeassistant").isFailure)
            assertTrue(bridge.saveConfig("ssl://broker.example.com:8883", "mqtt-user", "bad\u0000password", "homeassistant").isFailure)

            assertEquals("mqtt-user", bridge.loadConfig().getOrThrow()?.username)
            assertEquals("ssl://broker.example.com:8883", bridge.loadConfig().getOrThrow()?.brokerUrl)
        } finally {
            bridge.clearConfig()
        }
    }
}
