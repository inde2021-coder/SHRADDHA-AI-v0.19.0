package `in`.shraddha.ai.brain

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedFeatureStoreInstrumentedTest {
    private data class IsolatedStore(
        val store: EncryptedFeatureStore,
        val preferenceName: String,
        val keyAlias: String
    )

    private fun testStore(context: Context): IsolatedStore {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_feature_store_$suffix"
        val keyAlias = "shraddha_test_feature_store_aes_$suffix"
        return IsolatedStore(
            EncryptedFeatureStore(context, preferenceName, keyAlias),
            preferenceName,
            keyAlias
        )
    }

    private fun cleanup(context: Context, isolated: IsolatedStore) {
        context.getSharedPreferences(isolated.preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test fun relatedEncryptedWritesAndDeletesAreAtomic() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = testStore(context)
        val store = isolated.store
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
            cleanup(context, isolated)
        }
    }
    @Test fun notificationHistoryIsEncryptedAndCanBeDeleted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = testStore(context)
        val store = isolated.store
        val key = "notification_history_instrumented_test"
        val sample = "[{\"package\":\"example.app\",\"postedAt\":123}]"
        try {
            assertTrue(store.put(key, sample).isSuccess)
            assertEquals(sample, store.get(key).getOrThrow())
            val raw = context.getSharedPreferences(isolated.preferenceName, Context.MODE_PRIVATE).getString(key, null)
            assertTrue(raw != null)
            assertFalse(raw!!.contains("example.app"))
            assertTrue(store.remove(key))
            assertEquals("", store.get(key).getOrThrow())
        } finally {
            store.remove(key)
            cleanup(context, isolated)
        }
    }
}
