package `in`.shraddha.ai.link

/** Strictly binds a PC translation response to its original peer, request and language pair. */
internal object TranslationResponsePolicy {
    const val MAX_PENDING_AGE_MS = 10 * 60_000L
    data class Expected(val peerId: String, val createdAt: Long, val source: String, val target: String)

    fun isValid(
        requestId: String,
        peerId: String,
        nowMillis: Long,
        expected: Expected?,
        responseSource: String,
        responseTarget: String,
        ok: Boolean,
        translation: String,
        error: String
    ): Boolean {
        if (!requestId.matches(Regex("^[A-Za-z0-9_-]{12,64}$")) || peerId.isBlank() ||
            nowMillis <= 0L || expected == null || expected.peerId != peerId ||
            expected.createdAt <= 0L || expected.createdAt > nowMillis ||
            nowMillis - expected.createdAt > MAX_PENDING_AGE_MS ||
            expected.source !in setOf("hi", "mr", "sa", "en") ||
            expected.target !in setOf("hi", "mr", "sa", "en") ||
            expected.source == expected.target ||
            responseSource != expected.source || responseTarget != expected.target) return false

        return if (ok) translation.isNotBlank() && translation.length <= 20_000
        else error.isNotBlank() && error.length <= 500
    }
}
