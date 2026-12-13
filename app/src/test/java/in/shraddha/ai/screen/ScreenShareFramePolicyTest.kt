package `in`.shraddha.ai.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenShareFramePolicyTest {
    @Test fun onlyConfirmedSuccessfulFrameSendKeepsScreenCaptureRunning() {
        assertTrue(ScreenShareFramePolicy.shouldContinueAfterFrame(Result.success(true)))
        assertFalse(ScreenShareFramePolicy.shouldContinueAfterFrame(Result.success(false)))
        assertFalse(ScreenShareFramePolicy.shouldContinueAfterFrame(Result.failure(IllegalStateException("relay failed"))))
    }
}
