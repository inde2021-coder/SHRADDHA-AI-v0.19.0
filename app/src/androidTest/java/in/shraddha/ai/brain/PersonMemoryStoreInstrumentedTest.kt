package `in`.shraddha.ai.brain

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonMemoryStoreInstrumentedTest {
    private data class IsolatedStore(
        val store: PersonMemoryStore,
        val preferences: SharedPreferences,
        val keyAlias: String
    )

    private fun isolatedStore(context: Context): IsolatedStore {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_people_memory_$suffix"
        val keyAlias = "shraddha_test_people_memory_aes_$suffix"
        val encrypted = EncryptedFeatureStore(context, preferenceName, keyAlias)
        return IsolatedStore(
            store = PersonMemoryStore(context, encrypted),
            preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE),
            keyAlias = keyAlias
        )
    }

    private fun cleanup(context: Context, isolated: IsolatedStore) {
        runCatching { isolated.store.clear() }
        isolated.preferences.edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test
    fun onlineAiContextRedactsFinancialSecretsAndLongIdentifiers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val store = isolated.store
        try {
            store.save(
                name = "Asha",
                relationship = "Friend",
                notes = "बँक खाते 123456789012",
                explicitConsent = true,
                id = "person-sensitive-0001",
                now = 1_800_000_000_000L
            ).getOrThrow()
            store.setOnlineAiContextConsent(true).getOrThrow()
            val summary = store.onlineAiContextSummary().getOrThrow()
            assertTrue(summary.contains("Asha"))
            assertFalse(summary.contains("बँक खाते"))
            assertFalse(summary.contains("123456789012"))
            assertTrue(summary.contains("\"notes\":\"\""))
        } finally {
            cleanup(context, isolated)
        }
    }

    @Test
    fun onlineAiContextDoesNotExposeEmailOrPrivateNumberStoredAsName() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val store = isolated.store
        try {
            store.save(
                name = "asha.private@example.com",
                relationship = "Friend",
                notes = "Email asha.private@example.com",
                explicitConsent = true,
                id = "person-email-0001",
                now = 1_800_000_000_000L
            ).getOrThrow()
            store.save(
                name = "123456789012",
                relationship = "Relative",
                notes = "Normal family note",
                explicitConsent = true,
                id = "person-number-0002",
                now = 1_800_000_100_000L
            ).getOrThrow()
            store.setOnlineAiContextConsent(true).getOrThrow()
            val summary = store.onlineAiContextSummary().getOrThrow()
            assertFalse(summary.contains("asha.private@example.com"))
            assertFalse(summary.contains("123456789012"))
            assertFalse(summary.contains("Normal family note"))
        } finally {
            cleanup(context, isolated)
        }
    }

    @Test
    fun requiresConsentEncryptsRecordsAndSupportsDeletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val store = isolated.store
        val preferences = isolated.preferences
        try {
            assertTrue(store.save("Asha", "Friend", "Met at the workshop", explicitConsent = false).isFailure)
            assertTrue(store.save("Bad\nName", explicitConsent = true).isFailure)
            assertTrue(store.save("Hidden\u202EName", explicitConsent = true).isFailure)
            assertTrue(store.save("Asha", notes = "hidden\u0000control", explicitConsent = true).isFailure)
            assertTrue(store.validateBackupRecords(listOf(
                PersonMemoryStore.Person(
                    id = "person-bidi-0001",
                    name = "Hidden\u202EName",
                    relationship = "Friend",
                    notes = "",
                    consentedAt = 1L,
                    updatedAt = 1L
                )
            )).isFailure)
            val saved = store.save(
                name = "Asha",
                relationship = "Friend",
                notes = "Met at the workshop",
                explicitConsent = true,
                id = "person-test-0001",
                now = 1_800_000_000_000L
            ).getOrThrow()
            assertEquals("Asha", saved.name)
            assertEquals(1_800_000_000_000L, saved.consentedAt)
            assertEquals("Met at the workshop", store.findById(saved.id).getOrThrow()?.notes)
            assertEquals(1, store.list().getOrThrow().size)

            assertFalse(store.isOnlineAiContextAllowed().getOrThrow())
            assertEquals("", store.onlineAiContextSummary().getOrThrow())
            store.setOnlineAiContextConsent(true).getOrThrow()
            assertTrue(store.isOnlineAiContextAllowed().getOrThrow())
            assertTrue(store.onlineAiContextSummary().getOrThrow().contains("Asha"))

            store.save("Ravi", "Colleague", "New record", explicitConsent = true,
                id = "person-test-0002", now = 1_800_000_100_000L).getOrThrow()
            assertFalse(store.isOnlineAiContextAllowed().getOrThrow())
            assertEquals("", store.onlineAiContextSummary().getOrThrow())

            assertTrue(store.delete(saved.id).getOrThrow())
            assertTrue(store.delete("person-test-0002").getOrThrow())
            assertTrue(store.list().getOrThrow().isEmpty())
            assertFalse(store.delete(saved.id).getOrThrow())

            val backupRecord = store.save("Meera", "Neighbor", "Garden contact",
                explicitConsent = true, id = "person-test-0003",
                now = 1_800_000_200_000L).getOrThrow()
            val backup = store.exportForBackup().getOrThrow()
            store.setOnlineAiContextConsent(true).getOrThrow()
            store.restoreFromBackup(backup).getOrThrow()
            assertFalse(store.isOnlineAiContextAllowed().getOrThrow())
            assertEquals(backupRecord.name, store.list().getOrThrow().single().name)

            store.setOnlineAiContextConsent(true).getOrThrow()
            store.clear().getOrThrow()
            assertFalse(store.isOnlineAiContextAllowed().getOrThrow())
            assertTrue(store.list().getOrThrow().isEmpty())
            assertTrue(preferences.all.isNotEmpty())
        } finally {
            cleanup(context, isolated)
        }
    }
}
