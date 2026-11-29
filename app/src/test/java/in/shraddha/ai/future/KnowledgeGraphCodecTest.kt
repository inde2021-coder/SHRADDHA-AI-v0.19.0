package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeGraphCodecTest {
    @Test fun roundTripsHindiAndEnglishNodesAndRelationships() {
        val graph = KnowledgeGraph()
        graph.upsert(KnowledgeNode("person-1", "राहुल", "person", "Prefers Hindi replies", 100L))
        graph.upsert(KnowledgeNode("topic-1", "Tent House", "project", "Booking workflow", 200L))
        graph.connect("person-1", "works_on", "topic-1")

        val restored = KnowledgeGraphCodec.decode(KnowledgeGraphCodec.encode(graph))
        assertEquals(graph.allNodes(), restored.allNodes())
        assertEquals(graph.allEdges(), restored.allEdges())
        assertEquals(1, restored.linksFor("person-1").size)
    }

    @Test fun emptyGraphRoundTrips() {
        val restored = KnowledgeGraphCodec.decode(KnowledgeGraphCodec.encode(KnowledgeGraph()))
        assertTrue(restored.allNodes().isEmpty())
        assertTrue(restored.allEdges().isEmpty())
    }

    @Test fun rejectsUnsupportedVersionAndDanglingEdges() {
        try {
            KnowledgeGraphCodec.decode("KG9")
            throw AssertionError("Unsupported version should fail")
        } catch (_: IllegalArgumentException) { }

        val dangling = "KG1\nE|YQ|cmVsYXRpb24|Yg"
        try {
            KnowledgeGraphCodec.decode(dangling)
            throw AssertionError("Dangling edge should fail")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun graphRejectsBlankIdsInvalidTitlesAndSelfRelationships() {
        val graph = KnowledgeGraph()
        try { graph.upsert(KnowledgeNode("", "Title", "note")); throw AssertionError("Blank ID should fail") } catch (_: IllegalArgumentException) { }
        try { graph.upsert(KnowledgeNode("id", " ", "note")); throw AssertionError("Blank title should fail") } catch (_: IllegalArgumentException) { }
        try { graph.upsert(KnowledgeNode("invalid-time", "Invalid time", "note", updatedAt = 0L)); throw AssertionError("Invalid timestamp should fail") } catch (_: IllegalArgumentException) { }
        graph.upsert(KnowledgeNode("a", "Alpha", "note"))
        try { graph.connect("a", "related_to", "a"); throw AssertionError("Self-link should fail") } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsOversizedUtf8GraphPayloadBeforeDecoding() {
        val oversized = "KG1\n" + "N|" + "eA|" + "eA|" + "Tm90ZQ|" + "8J-YgA".repeat(12_000) + "|1"
        try {
            KnowledgeGraphCodec.decode(oversized)
            throw AssertionError("Oversized UTF-8 graph must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsUnnormalizedAndOversizedNodeFields() {
        val paddedId = "KG1\nN|IGlkIA|VGl0bGU|Tm90ZQ||1"
        try {
            KnowledgeGraphCodec.decode(paddedId)
            throw AssertionError("Whitespace-padded IDs must be rejected")
        } catch (_: IllegalArgumentException) { }

        val oversizedTitle = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("T".repeat(161).toByteArray(Charsets.UTF_8))
        val payload = "KG1\nN|aWQ|$oversizedTitle|Tm90ZQ||1"
        try {
            KnowledgeGraphCodec.decode(payload)
            throw AssertionError("Oversized titles must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsNonPositiveNodeTimestampsAndUnnormalizedRelationshipLabels() {
        val nodeWithInvalidTimestamp = "KG1\nN|aWQ|VGl0bGU|Tm90ZQ||0"
        try {
            KnowledgeGraphCodec.decode(nodeWithInvalidTimestamp)
            throw AssertionError("Non-positive node timestamps must be rejected")
        } catch (_: IllegalArgumentException) { }

        val nodes = "KG1\nN|YQ|QQ|Tm90ZQ||1\nN|Yg|Qg|Tm90ZQ||1"
        try {
            KnowledgeGraphCodec.decode("$nodes\nE|YQ|IHJlbGF0aW9uIA|Yg")
            throw AssertionError("Padded relationship labels must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsDuplicateRelationshipsAndInvalidRelationLengths() {
        val nodeA = "N|YQ|QQ|Tm90ZQ||1"
        val nodeB = "N|Yg|Qg|Tm90ZQ||1"
        val edge = "E|YQ|cmVsYXRlZA|Yg"
        try {
            KnowledgeGraphCodec.decode("KG1\n$nodeA\n$nodeB\n$edge\n$edge")
            throw AssertionError("Duplicate relationships must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            KnowledgeGraphCodec.decode("KG1\n$nodeA\n$nodeB\nE|YQ||Yg")
            throw AssertionError("Blank relationship labels must be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun removingNodeAlsoRemovesItsRelationships() {
        val graph = KnowledgeGraph()
        graph.upsert(KnowledgeNode("a", "Alpha", "note")); graph.upsert(KnowledgeNode("b", "Beta", "note"))
        graph.connect("a", "related_to", "b"); graph.remove("a")
        assertTrue(graph.allNodes().none { it.id == "a" }); assertTrue(graph.allEdges().isEmpty())
    }

    @Test fun graphEnforcesNodeAndRelationshipLimitsBeforeEncoding() {
        val graph = KnowledgeGraph()
        repeat(KnowledgeGraph.MAX_NODES) { graph.upsert(KnowledgeNode("n$it", "Node $it", "note")) }
        try { graph.upsert(KnowledgeNode("overflow", "Overflow", "note")); throw AssertionError("Node limit should fail") } catch (_: IllegalArgumentException) { }
        val links = KnowledgeGraph()
        links.upsert(KnowledgeNode("a", "A", "note")); links.upsert(KnowledgeNode("b", "B", "note"))
        repeat(KnowledgeGraph.MAX_EDGES) { links.connect("a", "relation_$it", "b") }
        try { links.connect("a", "overflow", "b"); throw AssertionError("Edge limit should fail") } catch (_: IllegalArgumentException) { }
    }
}
