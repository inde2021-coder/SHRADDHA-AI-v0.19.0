package `in`.shraddha.ai.brain

import android.content.Context
import `in`.shraddha.ai.future.KnowledgeNode
import `in`.shraddha.ai.future.PersistentKnowledgeGraph
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalKnowledgeConversationBridgeInstrumentedTest {
    @Test fun retrievalReturnsCitedLocalEvidenceAndNeverRequiresCloud() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LocalKnowledgeDocumentStore(context)
        val id = "bridge_test_" + System.currentTimeMillis()
        try {
            assertTrue(store.importText(
                consent = true,
                id = id,
                title = "Irrigation pump manual",
                sourceLabel = "User-selected manual",
                content = "Before starting the irrigation pump, check the water inlet valve and inspect the filter."
            ).isSuccess)

            val result = LocalKnowledgeConversationBridge(context).retrieve("irrigation pump water inlet")
            assertTrue(result.found)
            assertTrue(result.text.contains("water inlet valve"))
            assertEquals(1, result.citations.size)
            assertTrue(result.citations.single().contains("Irrigation pump manual"))
            assertFalse(result.text.contains("cloud", ignoreCase = true))
        } finally {
            store.delete(id)
        }
    }

    @Test fun personalMemoryRetrievalIncludesEncryptedKnowledgeGraphInHindi() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistentGraph = PersistentKnowledgeGraph(context)
        val graph = persistentGraph.load().getOrThrow()
        val id = "bridge_hindi_" + System.currentTimeMillis()
        graph.upsert(KnowledgeNode(id, "पसंदीदा भाषा", "preference", "मुझे हिंदी में जवाब देना", System.currentTimeMillis()))
        try {
            persistentGraph.save(graph).getOrThrow()
            val result = LocalKnowledgeConversationBridge(context).retrieve("हिंदी में जवाब")
            assertTrue(result.found)
            assertTrue(result.text.contains("मुझे हिंदी में जवाब देना"))
            assertTrue(result.citations.any { it.contains("पसंदीदा भाषा") })
        } finally {
            val latest = persistentGraph.load().getOrThrow()
            latest.remove(id)
            persistentGraph.save(latest).getOrThrow()
        }
    }

    @Test fun noMatchAndInvalidQueryAreExplicitAndDoNotInventEvidence() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = LocalKnowledgeConversationBridge(context)
        val missing = bridge.retrieve("rarely matching phrase 849201")
        assertFalse(missing.found)
        assertTrue(missing.citations.isEmpty())
        assertTrue(missing.text.contains("नहीं मिली"))

        val invalid = bridge.retrieve(" ")
        assertFalse(invalid.found)
        assertTrue(invalid.failure != null)
    }

    @Test fun documentQaUsesEncryptedKnowledgeRouteBeforeLocalModel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LocalKnowledgeDocumentStore(context)
        val id = "bridge_route_" + System.currentTimeMillis()
        var modelCalls = 0
        try {
            assertTrue(store.importText(
                consent = true,
                id = id,
                title = "Crop storage notes",
                sourceLabel = "Local notes",
                content = "Dry grain before storage and keep the storage room ventilated."
            ).isSuccess)
            val availability = OfflineFirstRoutingPolicy.Availability(
                deterministicSkillAvailable = false,
                localModelAvailable = true,
                localKnowledgeAvailable = false,
                networkAvailable = true,
                freeApiEnabledByUser = true,
                freeQuotaAvailable = true
            )
            val result = LocalKnowledgeConversationBridge(context).answer(
                OfflineFirstRoutingPolicy.TaskKind.DOCUMENT_QA,
                availability,
                LocalBrainCoordinator.Engines(localModel = { modelCalls++; "unrelated model answer" }),
                "grain storage ventilated"
            )
            assertEquals(OfflineFirstRoutingPolicy.Route.LOCAL_KNOWLEDGE, result.route)
            assertTrue(result.text.contains("storage room ventilated"))
            assertEquals(0, modelCalls)
            assertFalse(result.usedCloud)
        } finally {
            store.delete(id)
        }
    }
}
