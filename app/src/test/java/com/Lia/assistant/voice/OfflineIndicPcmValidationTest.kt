package com.Lia.assistant.voice

import org.junit.Assert.assertThrows
import org.junit.Test

class OfflineIndicPcmValidationTest {
    @Test fun acceptsBoundedNormalizedPcm() {
        validateOfflineIndicPcm(floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f))
    }

    @Test fun rejectsEmptyAudio() {
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(floatArrayOf()) }
    }

    @Test fun rejectsNanAndInfiniteSamples() {
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(floatArrayOf(0f, Float.NaN)) }
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(floatArrayOf(Float.POSITIVE_INFINITY)) }
    }

    @Test fun rejectsSamplesOutsideNormalizedPcmRange() {
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(floatArrayOf(1.01f)) }
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(floatArrayOf(-1.01f)) }
    }

    @Test fun rejectsSegmentsLongerThanSixtySeconds() {
        assertThrows(IllegalArgumentException::class.java) { validateOfflineIndicPcm(FloatArray(16_000 * 60 + 1)) }
    }
}
