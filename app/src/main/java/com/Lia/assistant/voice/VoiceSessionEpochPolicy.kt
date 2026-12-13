package com.Lia.assistant.voice

/** Pure epoch checks shared by reconnect scheduling, socket callbacks and notification actions. */
internal object VoiceSessionEpochPolicy {
    fun matchesSessionEpoch(expectedSessionId: Long, currentSessionId: Long): Boolean =
        expectedSessionId == currentSessionId

    /** A queued UI callback is valid only for the session that produced it. */
    fun isCurrentCallback(expectedSessionId: Long, currentSessionId: Long): Boolean =
        expectedSessionId == currentSessionId

    fun isCurrentSession(expectedSessionId: Long, currentSessionId: Long, active: Boolean): Boolean =
        active && expectedSessionId == currentSessionId

    /** A delayed offline-model verification may commit only while its original session is still active. */
    fun canCommitOfflineStartup(expectedSessionId: Long, currentSessionId: Long, active: Boolean): Boolean =
        isCurrentSession(expectedSessionId, currentSessionId, active)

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
