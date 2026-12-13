package `in`.shraddha.ai.future

import java.nio.charset.StandardCharsets
import java.util.Base64

/** Compact, versioned serializer for the encrypted personal knowledge graph. */
internal object KnowledgeGraphCodec {
    private const val VERSION = "KG1"
    private const val MAX_NODES = 100
    private const val MAX_EDGES = 300
    private const val MAX_BYTES = 60_000

    fun encode(graph: KnowledgeGraph): String {
        val nodes = graph.allNodes()
        val edges = graph.allEdges()
        require(nodes.size <= MAX_NODES) { "Knowledge graph is limited to $MAX_NODES notes" }
        require(edges.size <= MAX_EDGES) { "Knowledge graph is limited to $MAX_EDGES relationships" }
        val lines = mutableListOf(VERSION)
        nodes.forEach { node ->
            lines += listOf("N", enc(node.id), enc(node.label), enc(node.kind), enc(node.note), node.updatedAt.toString()).joinToString("|")
        }
        edges.forEach { edge ->
            lines += listOf("E", enc(edge.fromId), enc(edge.relation), enc(edge.toId)).joinToString("|")
        }
        val payload = lines.joinToString("\n")
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        try {
            require(bytes.size <= MAX_BYTES) { "Knowledge graph is too large to store" }
        } finally {
            bytes.fill(0)
        }
        return payload
    }

    fun decode(payload: String): KnowledgeGraph {
        require(payload.isNotBlank() && payload.length <= MAX_BYTES) { "Knowledge graph data is empty or too large" }
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        try {
            require(bytes.size <= MAX_BYTES) { "Knowledge graph data exceeds its UTF-8 size limit" }
        } finally {
            bytes.fill(0)
        }
        val lines = payload.lineSequence().toList()
        require(lines.size <= MAX_NODES + MAX_EDGES + 1) { "Knowledge graph contains too many records" }
        require(lines.firstOrNull() == VERSION) { "Unsupported knowledge graph format" }
        val graph = KnowledgeGraph()
        val nodes = linkedMapOf<String, KnowledgeNode>()
        val edges = mutableListOf<KnowledgeEdge>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            when (line.substringBefore("|")) {
                "N" -> {
                    val p = line.split("|")
                    require(p.size == 6) { "Invalid knowledge node record" }
                    val node = KnowledgeNode(dec(p[1]), dec(p[2]), dec(p[3]), dec(p[4]), p[5].toLong())
                    require(node.id.isNotBlank() && node.id.length <= 120 && node.id == node.id.trim()) { "Invalid knowledge node ID" }
                    require(node.label.isNotBlank() && node.label.length <= 160 && node.label == node.label.trim()) { "Invalid knowledge node title" }
                    require(node.kind.length <= 40 && node.kind == node.kind.trim() &&
                        node.note.length <= 1000 && node.updatedAt > 0L) {
                        "Knowledge node fields exceed their limits"
                    }
                    require(nodes.put(node.id, node) == null) { "Duplicate knowledge node ID" }
                    require(nodes.size <= MAX_NODES) { "Too many knowledge nodes" }
                }
                "E" -> {
                    val p = line.split("|")
                    require(p.size == 4) { "Invalid knowledge relationship record" }
                    val edge = KnowledgeEdge(dec(p[1]), dec(p[2]), dec(p[3]))
                    require(edge.fromId.length <= 120 && edge.toId.length <= 120 &&
                        edge.relation.length in 1..60 && edge.relation == edge.relation.trim()) {
                        "Knowledge relationship fields exceed their limits"
                    }
                    require(edge !in edges) { "Duplicate knowledge relationship" }
                    edges += edge
                    require(edges.size <= MAX_EDGES) { "Too many knowledge relationships" }
                }
                else -> error("Unknown knowledge graph record")
            }
        }
        nodes.values.forEach(graph::upsert)
        edges.forEach { edge ->
            require(nodes.containsKey(edge.fromId) && nodes.containsKey(edge.toId)) { "Relationship refers to a missing note" }
            graph.connect(edge.fromId, edge.relation, edge.toId)
        }
        return graph
    }

    private fun enc(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun dec(value: String): String =
        String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
}
