package com.Lia.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PiperVoiceProfileTest {
    @Test fun readsVoiceSpecificSynthesisParameters() {
        val profile = PiperVoiceProfile.fromJson(
            """{"inference":{"noise_scale":0.42,"noise_w":0.65,"length_scale":0.92}}"""
        )
        assertEquals(0.42f, profile.noiseScale, 0.0001f)
        assertEquals(0.65f, profile.noiseScaleW, 0.0001f)
        assertEquals(0.92f, profile.lengthScale, 0.0001f)
    }

    @Test fun usesCompatibleDefaultsWhenOptionalInferenceValuesAreMissing() {
        val profile = PiperVoiceProfile.fromJson("""{"audio":{"sample_rate":22050}}""")
        assertEquals(0.667f, profile.noiseScale, 0.0001f)
        assertEquals(0.8f, profile.noiseScaleW, 0.0001f)
        assertEquals(1.0f, profile.lengthScale, 0.0001f)
    }

    @Test fun rejectsUnsafeOrInvalidSynthesisParameters() {
        listOf(
            """{"inference":{"noise_scale":-0.1}}""",
            """{"inference":{"noise_w":2.1}}""",
            """{"inference":{"length_scale":0.1}}""",
            """{"inference":{"length_scale":99}}""",
            """{"inference":{"noise_scale":"fast"}}"""
        ).forEach { json ->
            val result = runCatching { PiperVoiceProfile.fromJson(json) }
            assertFalse("Expected invalid metadata to be rejected: $json", result.isSuccess)
        }
    }
}
