package com.Lia.assistant.voice

import java.text.Normalizer
import java.util.Locale

/**
 * Suppresses accidental duplicate offline command proposals without stopping or
 * restarting the microphone session. It never executes or authorizes an action.
 */
internal class OfflineCommandRepeatGate(
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS
) {
    private var previous = ""
    private var previousAt = 0L

    init {
        require(cooldownMillis in 1_000L..60_000L)
    }

    @Synchronized
    fun reset() {
        previous = ""
        previousAt = 0L
    }

    @Synchronized
    fun shouldSuppress(transcript: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val normalized = Normalizer.normalize(transcript, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_TRANSCRIPT_CHARS)
        if (normalized.isBlank() || nowMillis <= 0L) return false
        val elapsed = nowMillis - previousAt
        if (normalized == previous && elapsed in 0..cooldownMillis) return true
        previous = normalized
        previousAt = nowMillis
        return false
    }

    companion object {
        private const val DEFAULT_COOLDOWN_MILLIS = 6_000L
        private const val MAX_TRANSCRIPT_CHARS = 4_000
    }
}
