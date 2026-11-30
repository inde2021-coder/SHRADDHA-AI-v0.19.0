package `in`.shraddha.ai.link

/** Correlates a recovery-picker acknowledgement to the exact request and paired peer. */
object RecoveryPickerAckPolicy {
    fun matches(
        expectedActionId: String,
        expectedPeerId: String,
        receivedActionId: String,
        receivedPeerId: String
    ): Boolean {
        return expectedActionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) &&
            expectedPeerId.isNotBlank() && expectedPeerId.length <= 128 &&
            receivedActionId == expectedActionId &&
            receivedPeerId == expectedPeerId
    }
}
