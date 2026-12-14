package com.Lia.assistant.voice

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()

class ConversationMemoryBackupInstrumentedTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun optedInVoiceHistoryRoundTripsThroughDestinationKeystoreEncryption() {
        ConversationMemory.initialize(context)
        val original = ConversationMemory.exportForBackup(context)
        try {
            ConversationMemory.restoreFromBackup(context, disabledBackup()).getOrThrow()
            ConversationMemory.setPersistenceEnabled(context, true).getOrThrow()
            ConversationMemory.recordTurn(MemoryRole.USER, "Portable voice history test")
            ConversationMemory.recordTurn(MemoryRole.ASSISTANT, "History restored securely")

            val backup = ConversationMemory.exportForBackup(context)
            assertTrue(backup.getBoolean("enabled"))
            assertEquals(2, backup.getJSONArray("turns").length())

            ConversationMemory.setPersistenceEnabled(context, false).getOrThrow()
            ConversationMemory.restoreFromBackup(context, backup).getOrThrow()
            val restored = ConversationMemory.exportForBackup(context)

            assertTrue(restored.getBoolean("enabled"))
            assertEquals(2, restored.getJSONArray("turns").length())
            assertEquals("Portable voice history test",
                restored.getJSONArray("turns").getJSONObject(0).getString("text"))
            assertEquals("History restored securely",
                restored.getJSONArray("turns").getJSONObject(1).getString("text"))
        } finally {
            ConversationMemory.restoreFromBackup(context, original).getOrThrow()
        }
    }

    @Test
    fun disabledVoiceHistoryDoesNotExportOrRestoreTransientSessionTurns() {
        ConversationMemory.initialize(context)
        val original = ConversationMemory.exportForBackup(context)
        try {
            ConversationMemory.restoreFromBackup(context, disabledBackup()).getOrThrow()
            ConversationMemory.recordTurn(MemoryRole.USER, "Transient session only")

            val backup = ConversationMemory.exportForBackup(context)
            assertFalse(backup.getBoolean("enabled"))
            assertEquals(0, backup.getJSONArray("turns").length())

            ConversationMemory.restoreFromBackup(context, backup).getOrThrow()
            assertEquals(0, ConversationMemory.size())
        } finally {
            ConversationMemory.restoreFromBackup(context, original).getOrThrow()
        }
    }

    private fun disabledBackup() = org.json.JSONObject()
        .put("version", 1)
        .put("enabled", false)
        .put("turns", org.json.JSONArray())
}
