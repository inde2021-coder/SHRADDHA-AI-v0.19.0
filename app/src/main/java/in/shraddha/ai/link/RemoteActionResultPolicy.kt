package `in`.shraddha.ai.link

/** Correlates authenticated remote results with exactly one outstanding command. */
internal object RemoteActionResultPolicy {
    fun payloadKindMatches(expectedActionKind: String, payloadActionKind: String): Boolean =
        expectedActionKind.isNotBlank() && expectedActionKind.length <= 32 &&
            expectedActionKind == payloadActionKind

    fun matches(
        expectedPeerId: String,
        expectedActionId: String,
        expectedActionKind: String,
        receivedPeerId: String,
        receivedActionId: String,
        receivedActionKind: String
    ): Boolean {
        if (expectedPeerId.isBlank() || expectedActionKind.isBlank()) return false
        if (!expectedActionId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        return expectedPeerId == receivedPeerId &&
            expectedActionId == receivedActionId &&
            expectedActionKind == receivedActionKind
    }
}
