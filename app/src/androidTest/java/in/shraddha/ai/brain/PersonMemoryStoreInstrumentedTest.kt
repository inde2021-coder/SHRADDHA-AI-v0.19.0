package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonMemoryStoreInstrumentedTest {
    @Test fun onlineAiContextRedactsFinancialSecretsAndLongIdentifiers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PersonMemoryStore(context)
        try {
            store.clear().getOrThrow()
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
            store.clear().getOrThrow()
        }
    }

    @Test fun onlineAiContextDoesNotExposeEmailOrPrivateNumberStoredAsName() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = PersonMemoryStore(context)
        try {
            store.clear().getOrThrow()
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
            store.clear().getOrThrow()
        }
    }

    @Test fun requiresConsentEncryptsRecordsAndSupportsDeletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("shraddha_feature_store", Context.MODE_PRIVATE)
        val before = preferences.all.toMap()
        val store = PersonMemoryStore(context)
        try {
            assertTrue(store.save("Asha", "Friend", "Met at the workshop", explicitConsent = false).isFailure)
            assertTrue(store.save("Bad\nName", explicitConsent = true).isFailure)
            assertTrue(store.save("Asha", notes = "hidden\u0000control", explicitConsent = true).isFailure)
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

            // Third-party notes must not enter online prompts without a separate opt-in.
            assertFalse(store.isOnlineAiContextAllowed().getOrThrow())
            assertEquals("", store.onlineAiContextSummary().getOrThrow())
            store.setOnlineAiContextConsent(true).getOrThrow()
            assertTrue(store.isOnlineAiContextAllowed().getOrThrow())
            assertTrue(store.onlineAiContextSummary().getOrThrow().contains("Asha"))
            // Adding another person invalidates the global approval until all records are reviewed.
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
        } finally {
            val editor = preferences.edit().clear()
            before.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit())
        }
    }
}
