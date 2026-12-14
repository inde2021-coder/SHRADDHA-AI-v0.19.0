package `in`.shraddha.ai.brain

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.security.KeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedFeatureStoreInstrumentedTest {
    private val testPreferenceName = "shraddha_test_feature_store"
    private val testKeyAlias = "shraddha_test_feature_store_aes_v1"

    private fun testStore(context: Context) = EncryptedFeatureStore(
        context,
        preferenceName = testPreferenceName,
        keyAlias = testKeyAlias
    )

    private fun cleanup(context: Context) {
        context.getSharedPreferences(testPreferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(testKeyAlias)
            }
        }
    }

    @Test fun relatedEncryptedWritesAndDeletesAreAtomic() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = testStore(context)
        val first = "test_atomic_first"
        val second = "test_atomic_second"
        val third = "test_atomic_third"
        try {
            assertTrue(store.put(first, "old-first").isSuccess)
            assertTrue(store.put(second, "old-second").isSuccess)

            // The invalid second key makes the complete batch fail before commit.
            val rejected = store.putAll(linkedMapOf(first to "new-first", "invalid key" to "never-saved"))
            assertTrue(rejected.isFailure)
            assertEquals("old-first", store.get(first).getOrThrow())
            assertEquals("old-second", store.get(second).getOrThrow())

            assertTrue(store.putAllAndRemove(
                mapOf(first to "new-first", third to "new-third"),
                setOf(second)
            ).isSuccess)
            assertEquals("new-first", store.get(first).getOrThrow())
            assertEquals("", store.get(second).getOrThrow())
            assertEquals("new-third", store.get(third).getOrThrow())
        } finally {
            store.remove(first)
            store.remove(second)
            store.remove(third)
            cleanup(context)
        }
    }
    @Test fun notificationHistoryIsEncryptedAndCanBeDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = testStore(context)
        val key = "notification_history_instrumented_test"
        val sample = "[{\"package\":\"example.app\",\"postedAt\":123}]"
        try {
            assertTrue(store.put(key, sample).isSuccess)
            assertEquals(sample, store.get(key).getOrThrow())
            val raw = context.getSharedPreferences(testPreferenceName, Context.MODE_PRIVATE).getString(key, null)
            assertTrue(raw != null)
            assertFalse(raw!!.contains("example.app"))
            assertTrue(store.remove(key))
            assertEquals("", store.get(key).getOrThrow())
        } finally {
            store.remove(key)
            cleanup(context)
        }
    }
}
