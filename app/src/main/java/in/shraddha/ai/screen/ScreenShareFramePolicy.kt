package `in`.shraddha.ai.screen

/** Fail-closed decision for screen frames: exceptions are equivalent to a failed send. */
object ScreenShareFramePolicy {
    fun shouldContinueAfterFrame(sendResult: Result<Boolean>): Boolean =
        sendResult.getOrDefault(false)
}
