package `in`.shraddha.ai.future

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundAgentErrorPolicyTest {
    @Test
    fun redactsBearerSecretsAndFullRequestUrlsBeforePersistingFailures() {
        val safe = safeBackgroundAgentError(
            IllegalStateException(
                "Request failed https://gateway.example.com/api?access_token=supersecret " +
                    "Authorization: Bearer anothersecret\\u202E"
            )
        )
        assertTrue(safe.contains("[URL redacted]"))
        assertTrue(safe.contains("[redacted]"))
        assertFalse(safe.contains("supersecret"))
        assertFalse(safe.contains("anothersecret"))
        assertFalse(safe.contains("gateway.example.com"))
        assertFalse(safe.contains("\\u202E"))
        assertTrue(safe.length <= 1_000)
    }
}
