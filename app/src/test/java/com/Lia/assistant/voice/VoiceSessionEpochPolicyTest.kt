package com.Lia.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionEpochPolicyTest {
    @Test fun staleOfflineStartupCannotCommitAfterStopOrNewSession() {
        assertTrue(VoiceSessionEpochPolicy.canCommitOfflineStartup(12L, 12L, active = true))
        assertFalse(VoiceSessionEpochPolicy.canCommitOfflineStartup(12L, 13L, active = true))
        assertFalse(VoiceSessionEpochPolicy.canCommitOfflineStartup(12L, 12L, active = false))
    }

    @Test fun queuedOfflineCallbacksFromAnOlderSessionAreRejected() {
        assertTrue(VoiceSessionEpochPolicy.isCurrentCallback(21L, 21L))
        assertFalse(VoiceSessionEpochPolicy.isCurrentCallback(21L, 22L))
    }

    @Test fun reconnectChangesConnectionEpochButKeepsSessionStopTokenValid() {
        assertTrue(VoiceSessionEpochPolicy.isCurrentSession(12L, 12L, active = true))
        assertFalse(VoiceSessionEpochPolicy.isCurrentSession(12L, 13L, active = true))
        assertFalse(VoiceSessionEpochPolicy.isCurrentSession(12L, 12L, active = false))
    }

    @Test fun matchingStopTokenRemainsValidAfterSessionBecomesInactive() {
        assertTrue(VoiceSessionEpochPolicy.matchesSessionEpoch(12L, 12L))
        assertFalse(VoiceSessionEpochPolicy.matchesSessionEpoch(12L, 13L))
    }

    @Test fun staleSocketCallbacksAreRejectedWithinTheSameUserSession() {
        assertTrue(VoiceSessionEpochPolicy.isCurrentConnection(12L, 12L, 4L, 4L, true))
        assertFalse(VoiceSessionEpochPolicy.isCurrentConnection(12L, 12L, 4L, 5L, true))
        assertFalse(VoiceSessionEpochPolicy.isCurrentConnection(12L, 13L, 5L, 5L, true))
        assertFalse(VoiceSessionEpochPolicy.isCurrentConnection(12L, 12L, 5L, 5L, false))
    }
}
