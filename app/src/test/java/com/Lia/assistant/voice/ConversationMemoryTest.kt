package com.Lia.assistant.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationMemoryTest {
    @Test
    fun recordsOnlyNonBlankTurnsAndBuildsRoleAwareRecap() {
        ConversationMemory.clear()
        ConversationMemory.recordTurn(MemoryRole.USER, "  नमस्ते  ")
        ConversationMemory.recordTurn(MemoryRole.ASSISTANT, "नमस्ते, कैसे मदद करूँ?")
        ConversationMemory.recordTurn(MemoryRole.USER, "   ")

        assertEquals(2, ConversationMemory.size())
        val recap = ConversationMemory.recap()
        assertTrue(recap!!.contains("User: नमस्ते"))
        assertTrue(recap.contains("Assistant: नमस्ते, कैसे मदद करूँ?"))
        ConversationMemory.clear()
    }

    @Test
    fun retainsOnlyMostRecentTwelveTurns() {
        ConversationMemory.clear()
        repeat(15) { ConversationMemory.recordTurn(MemoryRole.USER, "turn-$it") }

        assertEquals(12, ConversationMemory.size())
        val recap = ConversationMemory.recap()!!
        assertFalse(recap.contains("turn-0"))
        assertFalse(recap.contains("turn-2"))
        assertTrue(recap.contains("turn-3"))
        assertTrue(recap.contains("turn-14"))
        ConversationMemory.clear()
    }

    @Test
    fun backupValidationAcceptsOnlyExplicitlyPersistedHistory() {
        val disabled = JSONObject().put("version", 1).put("enabled", false).put("turns", JSONArray())
        val enabled = JSONObject().put("version", 1).put("enabled", true)
            .put("turns", JSONArray().put(JSONObject().put("role", "USER").put("text", "नमस्ते")))

        assertTrue(ConversationMemory.validateBackup(disabled).isSuccess)
        assertTrue(ConversationMemory.validateBackup(enabled).isSuccess)
    }

    @Test
    fun recordTurnRejectsHindiMarathiFinancialDataAndLongIdentifiers() {
        ConversationMemory.clear()
        ConversationMemory.recordTurn(MemoryRole.USER, "बँक खाते 123456789012")
        ConversationMemory.recordTurn(MemoryRole.USER, "पेमेंट PIN 1234")
        ConversationMemory.recordTurn(MemoryRole.USER, "My API key is private")
        ConversationMemory.recordTurn(MemoryRole.USER, "ordinary meeting note")
        assertEquals(1, ConversationMemory.size())
        assertTrue(ConversationMemory.recap()!!.contains("ordinary meeting note"))
        ConversationMemory.clear()
    }

    @Test
    fun backupValidationRejectsUnconsentedOrSensitiveTurns() {
        val disabledWithData = JSONObject().put("version", 1).put("enabled", false)
            .put("turns", JSONArray().put(JSONObject().put("role", "USER").put("text", "private")))
        val sensitive = JSONObject().put("version", 1).put("enabled", true)
            .put("turns", JSONArray().put(JSONObject().put("role", "USER").put("text", "my OTP is 123456")))
        val malformed = JSONObject().put("version", 1).put("enabled", true)
            .put("turns", JSONArray().put(JSONObject().put("role", "SYSTEM").put("text", "hello")))
        val marathiFinancial = JSONObject().put("version", 1).put("enabled", true)
            .put("turns", JSONArray().put(JSONObject().put("role", "USER").put("text", "बँक खाते 123456789012")))

        assertTrue(ConversationMemory.validateBackup(disabledWithData).isFailure)
        assertTrue(ConversationMemory.validateBackup(sensitive).isFailure)
        assertTrue(ConversationMemory.validateBackup(malformed).isFailure)
        assertTrue(ConversationMemory.validateBackup(marathiFinancial).isFailure)
    }

    @Test
    fun clearRemovesSessionConversation() {
        ConversationMemory.clear()
        ConversationMemory.recordTurn(MemoryRole.USER, "temporary")
        ConversationMemory.clear()

        assertEquals(0, ConversationMemory.size())
        assertNull(ConversationMemory.recap())
    }
}
