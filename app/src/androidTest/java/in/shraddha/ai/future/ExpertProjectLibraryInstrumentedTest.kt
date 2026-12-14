package `in`.shraddha.ai.future

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import java.security.KeyStore
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertProjectLibraryInstrumentedTest {
    private data class IsolatedLibrary(
        val library: ExpertProjectLibrary,
        val store: EncryptedFeatureStore,
        val legacy: SharedPreferences,
        val preferences: SharedPreferences,
        val keyAlias: String
    )

    private fun isolatedLibrary(context: Context): IsolatedLibrary {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_expert_store_$suffix"
        val legacyName = "shraddha_test_expert_legacy_$suffix"
        val keyAlias = "shraddha_test_expert_store_aes_$suffix"
        val encrypted = EncryptedFeatureStore(context, preferenceName, keyAlias)
        val legacy = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
        return IsolatedLibrary(
            ExpertProjectLibrary(context, encrypted, legacyName),
            encrypted,
            legacy,
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE),
            keyAlias
        )
    }

    private fun cleanup(context: Context, isolated: IsolatedLibrary) {
        isolated.legacy.edit().clear().commit()
        isolated.preferences.edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test fun migratesLegacyPlaintextProjectsToEncryptedStoreAndClearsOldPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedLibrary(context)
        val legacy = isolated.legacy
        try {
            isolated.store.remove("expert_library_migrated_v1")
            isolated.store.remove("expert_project_library")
            val old = JSONObject()
                .put("title", "Old electronics course")
                .put("content", "Legacy generated lesson")
                .put("savedAt", 1_777_000_000_000L)
                .toString()
            legacy.edit().putStringSet("items", setOf(old)).commit()

            val entries = isolated.library.load().getOrThrow()
            assertEquals(1, entries.size)
            assertEquals("Old electronics course", entries.single().title)
            assertEquals("Legacy generated lesson", entries.single().content)
            assertTrue(legacy.all.isEmpty())
            assertEquals(1, org.json.JSONArray(isolated.store.get("expert_project_library").getOrThrow()).length())
        } finally {
            cleanup(context, isolated)
        }
    }

    @Test fun corruptLegacyProjectDataFailsClosedWithoutDeletingOriginal() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedLibrary(context)
        try {
            isolated.store.remove("expert_library_migrated_v1")
            isolated.store.remove("expert_project_library")
            isolated.legacy.edit().putStringSet("items", setOf("not-json")).commit()
            assertTrue(isolated.library.load().isFailure)
            assertTrue(isolated.legacy.all.isNotEmpty())
        } finally {
            cleanup(context, isolated)
        }
    }
}
