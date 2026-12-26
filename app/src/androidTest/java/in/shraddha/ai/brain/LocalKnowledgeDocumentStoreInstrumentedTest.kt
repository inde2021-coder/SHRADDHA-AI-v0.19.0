package `in`.shraddha.ai.brain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalKnowledgeDocumentStoreInstrumentedTest {
    private data class IsolatedStore(
        val documents: LocalKnowledgeDocumentStore,
        val encrypted: EncryptedFeatureStore,
        val preferences: android.content.SharedPreferences,
        val keyAlias: String
    )

    private fun isolatedStore(context: Context): IsolatedStore {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val preferenceName = "shraddha_test_knowledge_docs_$suffix"
        val keyAlias = "shraddha_test_knowledge_docs_aes_$suffix"
        val encrypted = EncryptedFeatureStore(context, preferenceName, keyAlias)
        return IsolatedStore(
            LocalKnowledgeDocumentStore(context, encrypted),
            encrypted,
            context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE),
            keyAlias
        )
    }

    private fun cleanup(isolated: IsolatedStore) {
        isolated.preferences.edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(isolated.keyAlias)
            }
        }
    }

    @Test fun approvedDocumentPersistsWithSourceCitationsAndEncryptedAtRest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val store = isolated.documents
        val id = "knowledge_test_" + UUID.randomUUID().toString().replace("-", "")
        val title = "Private calibration manual $id"
        val source = "User-selected local PDF import"
        val body = "Before operation, verify telescope calibration and align the optical axis. " +
            "Record the measured deviation and repeat calibration after transport."
        try {
            assertTrue(store.importText(true, id, title, source, content = body).isSuccess)
            val reopened = LocalKnowledgeDocumentStore(context, isolated.encrypted)
            val hit = reopened.search("telescope calibration", limit = 5).getOrThrow()
                .first { it.documentId == id }
            assertTrue(hit.citation.contains(title))
            assertTrue(hit.citation.contains(source))
            assertTrue(hit.excerpt.contains("calibration", ignoreCase = true))
            assertEquals(1, reopened.listDocuments().getOrThrow().count { it.id == id })

            val ciphertext = isolated.preferences.getString("knowledge_doc_$id", null)
                ?: error("Encrypted document record missing")
            assertFalse(ciphertext.contains(title))
            assertFalse(ciphertext.contains(body))
            assertTrue(reopened.delete(id).getOrThrow())
            assertFalse(reopened.listDocuments().getOrThrow().any { it.id == id })
        } finally {
            store.delete(id)
            cleanup(isolated)
        }
    }

    @Test fun importRequiresExplicitConsentAndSafeSourceUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        try {
            val id = "knowledge_policy_" + UUID.randomUUID().toString().replace("-", "")
            assertTrue(isolated.documents.importText(
                false, id, "Title", "User text", content = "approved content"
            ).isFailure)
            assertTrue(isolated.documents.importText(
                true, id, "Title", "User text", "http://example.invalid/file", "approved content"
            ).isFailure)
        } finally {
            cleanup(isolated)
        }
    }

    @Test fun exactPhraseAndTitleRelevanceRankAboveScatteredTermMatches() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = isolatedStore(context)
        val store = isolated.documents
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val exactId = "knowledge_exact_$suffix"
        val broadId = "knowledge_broad_$suffix"
        try {
            assertTrue(store.importText(true, exactId, "Telescope calibration guide", "Approved manual",
                content = "Telescope calibration must be completed before every observation.").isSuccess)
            assertTrue(store.importText(true, broadId, "General observatory notes", "Approved notes",
                content = "The telescope is stored in the dome. Later, the team reviews calibration records.").isSuccess)
            val hits = store.search("telescope calibration", limit = 10).getOrThrow()
            assertTrue(hits.isNotEmpty())
            assertEquals(exactId, hits.first().documentId)
            assertTrue(hits.first().score > hits.firstOrNull { it.documentId == broadId }!!.score)
            assertTrue(hits.first().citation.contains("Telescope calibration guide"))
        } finally {
            store.delete(exactId)
            store.delete(broadId)
            cleanup(isolated)
        }
    }
}
