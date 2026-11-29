package `in`.shraddha.ai.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneRemoteActionPolicyTest {
    @Test fun acceptsOnlyActionsImplementedByAccessibilityService() {
        listOf("tap", "swipe", "type", "click_text", "open_app", "home", "back", "scroll").forEach { kind ->
            val fields = when (kind) {
                "tap" -> mapOf("kind" to kind, "x" to 0.5, "y" to 0.5)
                "swipe" -> mapOf("kind" to kind, "x1" to 0.1, "y1" to 0.2, "x2" to 0.8, "y2" to 0.9)
                "type", "click_text" -> mapOf("kind" to kind, "text" to "hello")
                "open_app" -> mapOf("kind" to kind, "appName" to "Settings")
                else -> mapOf("kind" to kind)
            }
            assertTrue("$kind should be supported", PhoneRemoteActionPolicy.isValid(fields))
        }
    }

    @Test fun rejectsWindowsOnlyAndUnknownActionsOnPhoneReceiver() {
        listOf("power", "ocr", "hardware_status", "akkps_workflow", "run_shell", "unknown").forEach { kind ->
            assertFalse(kind, PhoneRemoteActionPolicy.isValid(mapOf("kind" to kind)))
        }
    }

    @Test fun rejectsOutOfRangeAndNonFiniteCoordinates() {
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "tap", "x" to 1.01, "y" to 0.5)))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "tap", "x" to Double.NaN, "y" to 0.5)))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "swipe", "x1" to 0.0, "y1" to 0.0, "x2" to 2.0, "y2" to 1.0)))
    }

    @Test fun rejectsExtraFieldsAndSensitiveTextPrompts() {
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "home", "command" to "anything")))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "type", "text" to "Enter your OTP 123456")))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "type", "text" to "PIN")))
    }

    @Test fun enforcesTextAndApplicationBounds() {
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "click_text", "text" to "x".repeat(121))))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "type", "text" to "x".repeat(2001))))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "open_app", "appName" to "../Settings")))
        assertFalse(PhoneRemoteActionPolicy.isValid(mapOf("kind" to "open_app", "appName" to "C:/Windows")))
    }
}
