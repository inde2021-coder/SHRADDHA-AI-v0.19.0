package com.Lia.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCommandRepeatGateTest {
    @Test fun suppressesOnlyTheSameRecentCommand() {
        val gate = OfflineCommandRepeatGate(6_000L)
        assertFalse(gate.shouldSuppress("किसान खोलो", 10_000L))
        assertTrue(gate.shouldSuppress("  किसान   खोलो ", 15_000L))
        assertFalse(gate.shouldSuppress("प्लॉट खोलो", 15_100L))
        assertFalse(gate.shouldSuppress("किसान खोलो", 22_000L))
    }

    @Test fun normalizesUnicodeAndCaseForDuplicateDetection() {
        val gate = OfflineCommandRepeatGate()
        assertFalse(gate.shouldSuppress("Open Farmer", 1_000L))
        assertTrue(gate.shouldSuppress("open farmer", 2_000L))
    }

    @Test fun resetAllowsSameCommandAtNextVoiceSession() {
        val gate = OfflineCommandRepeatGate()
        assertFalse(gate.shouldSuppress("किसान खोलो", 10_000L))
        assertTrue(gate.shouldSuppress("किसान खोलो", 11_000L))
        gate.reset()
        assertFalse(gate.shouldSuppress("किसान खोलो", 11_100L))
    }

    @Test fun invalidTimeAndBlankTranscriptsDoNotPoisonTheGate() {
        val gate = OfflineCommandRepeatGate()
        assertFalse(gate.shouldSuppress("", 1_000L))
        assertFalse(gate.shouldSuppress("farmer open", 0L))
        assertFalse(gate.shouldSuppress("farmer open", 2_000L))
    }
}
