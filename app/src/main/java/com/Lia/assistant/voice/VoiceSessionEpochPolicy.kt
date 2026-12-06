package com.Lia.assistant.voice

/** Pure epoch checks shared by reconnect scheduling, socket callbacks and notification actions. */
internal object VoiceSessionEpochPolicy {
    fun matchesSessionEpoch(expectedSessionId: Long, currentSessionId: Long): Boolean =
        expectedSessionId == currentSessionId

    fun isCurrentSession(expectedSessionId: Long, currentSessionId: Long, active: Boolean): Boolean =
        active && expectedSessionId == currentSessionId

    fun isCurrentConnection(
        expectedSessionId: Long,
        currentSessionId: Long,
        expectedConnectionEpoch: Long,
        currentConnectionEpoch: Long,
        active: Boolean
    ): Boolean = active &&
        expectedSessionId == currentSessionId &&
        expectedConnectionEpoch == currentConnectionEpoch
}
