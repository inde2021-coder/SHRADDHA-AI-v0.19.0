package com.Lia.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitaVoiceLessonCommandTest {
    @Test
    fun recognizesRomanHindiAndEnglishRecitationRequests() {
        assertTrue(GitaVoiceLesson.matches("Bhagwat Geeta Hindi Sanskrit me bolo"))
        assertTrue(GitaVoiceLesson.matches("Geeta ka adhyay 2 shlok 47 sunao"))
        assertTrue(GitaVoiceLesson.matches("Read Bhagavad Gita chapter 2 verse 47"))
    }

    @Test
    fun doesNotCaptureUnrelatedConversation() {
        assertFalse(GitaVoiceLesson.matches("Geeta naam ka matlab kya hai"))
        assertFalse(GitaVoiceLesson.matches("Tell me about Indian history"))
    }
}
