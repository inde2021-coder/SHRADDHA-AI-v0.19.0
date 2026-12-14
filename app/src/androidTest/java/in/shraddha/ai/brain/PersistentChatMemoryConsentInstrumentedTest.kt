package `in`.shraddha.ai.brain

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PersistentChatMemoryConsentInstrumentedTest {
    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()

    private fun withIsolatedMemory(block: (Context, PersistentChatMemoryStorageConfig) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val storage = PersistentChatMemoryStorageConfig(
            preferenceName = "shraddha_test_chat_consent_$suffix",
            secureVaultPreferenceName = "shraddha_test_chat_vault_$suffix",
            secureVaultKeyAlias = "shraddha_test_chat_consent_aes_$suffix"
        )
        try {
            block(context, storage)
        } finally {
            runCatching { PersistentChatMemory.setEnabled(context, false, storage) }
            context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences(storage.secureVaultPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(storage.secureVaultKeyAlias)
                }
            }
        }
    }

    @Test fun revokingConsentSynchronouslyDeletesEncryptedRecap() = withIsolatedMemory { context, storage ->
        val vault = SecureMemoryVault(context, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertTrue(PersistentChatMemory.record(context, "User", "private recap", storage).isSuccess)
        assertEquals("User: private recap", PersistentChatMemory.recap(context, storage))

        PersistentChatMemory.setEnabled(context, false, storage)

        assertFalse(PersistentChatMemory.isEnabled(context, storage))
        assertEquals("", vault.load().getOrThrow())
        assertNull(PersistentChatMemory.recap(context, storage))
    }

    @Test fun interruptedRevocationTombstonePreventsOldRecapFromReappearing() = withIsolatedMemory { context, storage ->
        val prefs = context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE)
        val vault = SecureMemoryVault(context, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
        assertTrue(vault.save("old private recap").isSuccess)
        assertTrue(prefs.edit()
            .putBoolean("remember_conversations", false)
            .putBoolean("conversation_memory_clear_pending", true)
            .commit())

        assertFalse(PersistentChatMemory.isEnabled(context, storage))
        assertNull(PersistentChatMemory.recap(context, storage))

        PersistentChatMemory.setEnabled(context, true, storage)

        assertTrue(PersistentChatMemory.isEnabled(context, storage))
        assertEquals("", vault.load().getOrThrow())
    }

    @Test fun freshOptInDoesNotRestoreRecapFromEarlierDisabledPeriod() = withIsolatedMemory { context, storage ->
        val prefs = context.getSharedPreferences(storage.preferenceName, Context.MODE_PRIVATE)
        val vault = SecureMemoryVault(context, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
        assertTrue(vault.save("recap from before opt-out").isSuccess)
        assertTrue(prefs.edit()
            .putBoolean("remember_conversations", false)
            .putBoolean("conversation_memory_clear_pending", false)
            .commit())

        PersistentChatMemory.setEnabled(context, true, storage)

        assertTrue(PersistentChatMemory.isEnabled(context, storage))
        assertEquals("", vault.load().getOrThrow())
    }

    @Test fun cloudPromptSharingRequiresSeparateOptInAndIsRevokedWithLocalMemory() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        assertFalse(runCatching {
            PersistentChatMemory.setCloudPromptSharingEnabled(context, true, storage)
        }.isSuccess)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertFalse(PersistentChatMemory.isCloudPromptSharingEnabled(context, storage))
        assertTrue(PersistentChatMemory.setCloudPromptSharingEnabled(context, true, storage))
        assertTrue(PersistentChatMemory.isCloudPromptSharingEnabled(context, storage))

        PersistentChatMemory.setEnabled(context, false, storage)
        assertFalse(PersistentChatMemory.isCloudPromptSharingEnabled(context, storage))
        PersistentChatMemory.setEnabled(context, true, storage)
        assertFalse(
            "A fresh local-memory consent must not restore old cloud prompt consent",
            PersistentChatMemory.isCloudPromptSharingEnabled(context, storage)
        )
    }

    @Test fun cloudPromptRecapIsUnavailableUntilSeparateConsentAndAfterRevocation() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertTrue(PersistentChatMemory.record(context, "User", "approved local recap", storage).isSuccess)

        assertNull(PersistentChatMemory.cloudPromptRecap(context, storage))
        assertTrue(PersistentChatMemory.setCloudPromptSharingEnabled(context, true, storage))
        assertEquals("User: approved local recap", PersistentChatMemory.cloudPromptRecap(context, storage))

        assertTrue(PersistentChatMemory.setCloudPromptSharingEnabled(context, false, storage))
        assertNull(PersistentChatMemory.cloudPromptRecap(context, storage))
    }

    @Test fun unreadableEncryptedRecapIsNotReplacedByNewTurn() = withIsolatedMemory { context, storage ->
        val vaultPrefs = context.getSharedPreferences(storage.secureVaultPreferenceName, Context.MODE_PRIVATE)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertTrue(vaultPrefs.edit().putString("slot_memory", "corrupt-payload").commit())

        val result = PersistentChatMemory.record(context, "Assistant", "new turn", storage)

        assertTrue(result.isFailure)
        assertEquals("corrupt-payload", vaultPrefs.getString("slot_memory", null))
    }

    @Test fun enabledEncryptedRecapFeedsNextVoicePromptAndDisabledMemoryUsesSessionOnly() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertTrue(PersistentChatMemory.record(context, "User", "saved encrypted context", storage).isSuccess)
        assertEquals(
            "User: saved encrypted context",
            PersistentChatMemory.promptRecap(context, "current session only", storage)
        )

        PersistentChatMemory.setEnabled(context, false, storage)
        assertEquals("current session only", PersistentChatMemory.promptRecap(context, "current session only", storage))
    }

    @Test fun explicitClearDeletesRecapWithoutRevokingConsent() = withIsolatedMemory { context, storage ->
        PersistentChatMemory.setEnabled(context, false, storage)
        PersistentChatMemory.setEnabled(context, true, storage)
        assertTrue(PersistentChatMemory.record(context, "User", "temporary recap", storage).isSuccess)

        assertTrue(PersistentChatMemory.clear(context, storage))

        val vault = SecureMemoryVault(context, storage.secureVaultPreferenceName, storage.secureVaultKeyAlias)
        assertEquals("", vault.load().getOrThrow())
        assertTrue("Clearing recap should not silently revoke opt-in consent",
            PersistentChatMemory.isEnabled(context, storage))
    }
}
