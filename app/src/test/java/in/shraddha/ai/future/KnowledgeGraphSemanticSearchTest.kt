package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeGraphSemanticSearchTest {
    @Test fun findsHindiNotesUsingDevanagariFeatures() {
        val graph = KnowledgeGraph()
        val expected = KnowledgeNode("hindi", "पसंदीदा भाषा", "preference", "मुझे हिंदी में जवाब देना", 10L)
        graph.upsert(expected)
        graph.upsert(KnowledgeNode("other", "Tent House", "project", "Steel utensils rental", 20L))

        assertEquals("hindi", KnowledgeGraphSemanticSearch.search(graph, "हिंदी में जवाब").first().id)
    }

    @Test fun findsEnglishNotesAndPrioritizesTitleMatches() {
        val graph = KnowledgeGraph()
        graph.upsert(KnowledgeNode("title", "Windows workspace profile", "project", "Custom desktop setup", 10L))
        graph.upsert(KnowledgeNode("note", "Desktop setup", "note", "Windows workspace profile details", 20L))

        assertEquals("title", KnowledgeGraphSemanticSearch.search(graph, "Windows workspace").first().id)
    }

    @Test fun relationshipContextMakesLinkedNodesDiscoverable() {
        val graph = KnowledgeGraph()
        graph.upsert(KnowledgeNode("customer", "Customer", "person", "Rental account", 10L))
        graph.upsert(KnowledgeNode("booking", "Tent House", "project", "Utensil rental", 20L))
        graph.connect("customer", "reserves_for", "booking")

        val results = KnowledgeGraphSemanticSearch.search(graph, "reserves")
        assertEquals(setOf("customer", "booking"), results.map { it.id }.toSet())
    }

    @Test fun emptyQueriesAndEmptyGraphsReturnNoResults() {
        val graph = KnowledgeGraph()
        assertTrue(KnowledgeGraphSemanticSearch.search(graph, "Hindi").isEmpty())
        graph.upsert(KnowledgeNode("one", "Hindi", "preference"))
        assertTrue(KnowledgeGraphSemanticSearch.search(graph, "   ").isEmpty())
    }

    @Test fun resultLimitIsValidatedAndApplied() {
        val graph = KnowledgeGraph()
        repeat(4) { graph.upsert(KnowledgeNode("n$it", "Shared topic $it", "note", "shared topic")) }
        assertEquals(2, KnowledgeGraphSemanticSearch.search(graph, "shared topic", 2).size)
        try {
            KnowledgeGraphSemanticSearch.search(graph, "shared", 0)
            throw AssertionError("Invalid limit should fail")
        } catch (_: IllegalArgumentException) { }
    }
}
