package `in`.shraddha.ai.vision

/** Pure gate for reusing Live Eyes text in an online chat prompt. */
internal object VisualContextSharingPolicy {
    fun approvedObservation(
        cloudSceneConsent: Boolean,
        onlineAiConsent: Boolean,
        liveEyesActive: Boolean,
        observation: String
    ): String {
        if (!cloudSceneConsent || !onlineAiConsent || !liveEyesActive) return ""
        return observation.trim().take(MAX_CONTEXT_CHARS)
    }

    private const val MAX_CONTEXT_CHARS = 1_200
}
