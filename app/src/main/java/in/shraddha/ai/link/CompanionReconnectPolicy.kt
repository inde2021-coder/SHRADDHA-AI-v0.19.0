package `in`.shraddha.ai.link

/** Bounded exponential reconnect delay; retrying transport never replays an action. */
object CompanionReconnectPolicy {
    const val MAX_ATTEMPTS = 6
    const val MAX_DELAY_SECONDS = 60

    fun delaySeconds(attempt: Int): Int {
        if (attempt >= MAX_ATTEMPTS) return MAX_DELAY_SECONDS
        val boundedAttempt = attempt.coerceAtLeast(0)
        return (1 shl boundedAttempt.coerceAtMost(5)).coerceAtMost(MAX_DELAY_SECONDS)
    }

    fun nextAttempt(attempt: Int): Int = (attempt + 1).coerceIn(0, MAX_ATTEMPTS)
}
