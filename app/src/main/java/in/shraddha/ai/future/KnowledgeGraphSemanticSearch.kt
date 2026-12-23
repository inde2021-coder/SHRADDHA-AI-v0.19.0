package `in`.shraddha.ai.future

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Lightweight, on-device multilingual retrieval for the existing user-controlled knowledge graph.
 *
 * This is not a remote embedding service or an LLM. It uses Unicode word features and
 * character n-grams so Hindi/Devanagari and Latin queries can match without uploading notes.
 */
object KnowledgeGraphSemanticSearch {
    private val wordPattern = Regex("[\\p{L}\\p{M}\\p{N}_-]{2,}")

    fun search(graph: KnowledgeGraph, query: String, limit: Int = 10): List<KnowledgeNode> {
        require(limit in 1..50) { "Search limit must be between 1 and 50" }
        val queryFeatures = features(query)
        if (queryFeatures.isEmpty()) return emptyList()

        val documents = graph.allNodes()
        if (documents.isEmpty()) return emptyList()

        val nodesById = documents.associateBy { it.id }
        val documentFeatures = documents.associate { node ->
            val features = weightedFeatures(node).toMutableMap()
            // Bring the graph structure into retrieval: a relationship and the linked
            // node's title are weak context, never stronger than the node's own title.
            graph.linksFor(node.id).forEach { edge ->
                addFeatures(features, edge.relation.replace('_', ' '), 0.35)
                val relatedId = if (edge.fromId == node.id) edge.toId else edge.fromId
                nodesById[relatedId]?.let { related ->
                    addFeatures(features, related.label, 0.25)
                }
            }
            node.id to features
        }
        val documentFrequency = mutableMapOf<String, Int>()
        documentFeatures.values.forEach { tokens ->
            tokens.keys.forEach { token -> documentFrequency[token] = (documentFrequency[token] ?: 0) + 1 }
        }
        val totalDocuments = documents.size.toDouble()
        val idf = documentFrequency.mapValues { (_, frequency) ->
            ln((totalDocuments + 1.0) / (frequency + 1.0)) + 1.0
        }
        val queryVector = weightedVector(queryFeatures, idf)
        val queryNorm = norm(queryVector)
        if (queryNorm == 0.0) return emptyList()

        return documents.mapNotNull { node ->
            val vector = weightedVector(documentFeatures[node.id].orEmpty(), idf)
            val denominator = queryNorm * norm(vector)
            if (denominator <= 0.0) null
            else node to (dot(queryVector, vector) / denominator)
        }
            .filter { (_, score) -> score > 0.0 }
            .sortedWith(compareByDescending<Pair<KnowledgeNode, Double>> { it.second }
                .thenByDescending { it.first.updatedAt })
            .take(limit)
            .map { it.first }
    }

    private fun weightedFeatures(node: KnowledgeNode): Map<String, Double> {
        val result = mutableMapOf<String, Double>()
        addFeatures(result, node.label, 2.0)
        addFeatures(result, node.note, 1.0)
        addFeatures(result, node.kind, 0.5)
        return result
    }

    private fun features(value: String): Map<String, Double> {
        val result = mutableMapOf<String, Double>()
        addFeatures(result, value, 1.0)
        return result
    }

    private fun addFeatures(target: MutableMap<String, Double>, value: String, weight: Double) {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        wordPattern.findAll(normalized).forEach { match ->
            val points = match.value.codePoints().toArray()
            val word = String(points, 0, points.size)
            target["w:$word"] = (target["w:$word"] ?: 0.0) + weight
            for (size in 2..minOf(4, points.size)) {
                for (start in 0..points.size - size) {
                    val gram = String(points.copyOfRange(start, start + size), 0, size)
                    val key = "g:$gram"
                    target[key] = (target[key] ?: 0.0) + weight * 0.35
                }
            }
        }
    }

    private fun weightedVector(features: Map<String, Double>, idf: Map<String, Double>): Map<String, Double> =
        features.mapNotNull { (token, frequency) ->
            val inverseFrequency = idf[token] ?: return@mapNotNull null
            token to (frequency * inverseFrequency)
        }.toMap()

    private fun norm(vector: Map<String, Double>): Double =
        sqrt(vector.values.sumOf { it * it })

    private fun dot(left: Map<String, Double>, right: Map<String, Double>): Double =
        left.entries.sumOf { (token, value) -> value * (right[token] ?: 0.0) }
}
