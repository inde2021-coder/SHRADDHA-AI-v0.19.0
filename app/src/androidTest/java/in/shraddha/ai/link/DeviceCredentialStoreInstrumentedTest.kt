package `in`.shraddha.ai.link

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStore
import java.util.UUID

class DeviceCredentialStoreInstrumentedTest {
    @Test fun missingKeystoreKeyCannotOverwriteExistingEncryptedPairing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val prefsName = "credential_store_test_$suffix"
        val alias = "shraddha_test_$suffix"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store = DeviceCredentialStore(context, prefsName, alias)
        try {
            store.save("session-123456789012", "0123456789abcdef01234567", "t".repeat(32), "https://relay.example")
            val originalIv = prefs.getString("iv", null)
            val originalPayload = prefs.getString("payload", null)
            assertTrue(!originalIv.isNullOrBlank())
            assertTrue(!originalPayload.isNullOrBlank())

            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            assertTrue(keyStore.containsAlias(alias))
            keyStore.deleteEntry(alias)

            val failure = runCatching {
                store.save("session-abcdefghijkl", "89abcdef0123456701234567", "n".repeat(32), "https://relay.example")
            }.exceptionOrNull()
            assertNotEquals(null, failure)
            assertEquals(originalIv, prefs.getString("iv", null))
            assertEquals(originalPayload, prefs.getString("payload", null))
            assertTrue(store.loadResult().isFailure)
        } finally {
            prefs.edit().clear().commit()
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }

    @Test fun freshCredentialStoreCreatesKeyWhenNoEncryptedRecordExists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val prefsName = "credential_store_fresh_$suffix"
        val alias = "shraddha_fresh_$suffix"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store = DeviceCredentialStore(context, prefsName, alias)
        try {
            store.save("session-123456789012", "0123456789abcdef01234567", "t".repeat(32), "https://relay.example")
            assertEquals("0123456789abcdef01234567", store.loadResult().getOrThrow()?.deviceId)
        } finally {
            prefs.edit().clear().commit()
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }
}
