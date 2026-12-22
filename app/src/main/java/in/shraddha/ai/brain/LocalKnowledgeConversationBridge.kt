package `in`.shraddha.ai.brain

import android.content.Context
import `in`.shraddha.ai.future.PersistentKnowledgeGraph

/**
 * Connects the encrypted document store to the offline-first brain.
 * Returns source excerpts instead of inventing facts when retrieval is empty.
 * Never syncs documents, invokes a provider, or uploads the query.
 */
class LocalKnowledgeConversationBridge(context: Context) {
    data class ContextResult(
        val found: Boolean,
        val text: String,
        val citations: List<String>,
        val failure: String? = null
    )

    private val documents = LocalKnowledgeDocumentStore(context.applicationContext)
    private val graph = PersistentKnowledgeGraph(context.applicationContext)

    /** Routes document/personal-memory requests through encrypted retrieval first. */
    fun answer(
        task: OfflineFirstRoutingPolicy.TaskKind,
        availability: OfflineFirstRoutingPolicy.Availability,
        engines: LocalBrainCoordinator.Engines,
        query: String
    ): LocalBrainCoordinator.Outcome {
        val knowledgeEngines = engines.copy(localKnowledge = { retrieve(query).text })
        return LocalBrainCoordinator.answer(
            task,
            availability.copy(localKnowledgeAvailable = true),
            knowledgeEngines
        )
    }

    fun retrieve(query: String, limit: Int = DEFAULT_HIT_LIMIT): ContextResult {
        if (query.isBlank() || query.length > MAX_QUERY_CHARS) {
            return ContextResult(false, "कृपया 1 से $MAX_QUERY_CHARS अक्षरों का प्रश्न लिखें।",
                emptyList(), "Invalid knowledge query")
        }
        val hits = documents.search(query.trim(), limit.coerceIn(1, DEFAULT_HIT_LIMIT))
            .getOrElse { error ->
                return ContextResult(false,
                    "स्थानीय निजी ज्ञान अभी पढ़ा नहीं जा सका। कोई cloud fallback नहीं किया गया।",
                    emptyList(), error.message ?: error.javaClass.simpleName)
            }
        if (hits.isEmpty()) {
            return ContextResult(false,
                "आपके सुरक्षित स्थानीय दस्तावेज़ों में इस प्रश्न से संबंधित प्रमाणित जानकारी नहीं मिली।",
                emptyList())
        }

        val graphHits = graph.search(query.trim(), limit.coerceIn(1, DEFAULT_HIT_LIMIT))
            .getOrElse { error ->
                return ContextResult(false,
                    "सुरक्षित स्थानीय Knowledge Graph अभी पढ़ा नहीं जा सका। कोई cloud fallback नहीं किया गया।",
                    emptyList(), error.message ?: error.javaClass.simpleName)
            }
        if (hits.isEmpty() && graphHits.isEmpty()) {
            return ContextResult(false,
                "आपके सुरक्षित स्थानीय दस्तावेज़ों और Knowledge Graph में इस प्रश्न से संबंधित जानकारी नहीं मिली।",
                emptyList())
        }

        val citations = (hits.map { it.citation } + graphHits.map { "Knowledge Graph: ${it.label}" }).distinct()
        val contextText = buildString {
            append("नीचे केवल उपयोगकर्ता के encrypted local documents और encrypted Knowledge Graph से मिले स्रोत-अंश हैं। ")
            append("उत्तर इन्हीं अंशों तक सीमित रखें; जानकारी न मिले तो स्पष्ट बताएं।\n\n")
            var index = 0
            hits.forEach { hit ->
                append("[").append(++index).append("] ")
                    .append(hit.excerpt.trim())
                    .append("\nSource: ").append(hit.citation)
                hit.sourceUri?.let { append("\nSource URI: ").append(it) }
                append("\n\n")
            }
            graphHits.forEach { node ->
                append("[").append(++index).append("] ").append(node.label)
                if (node.note.isNotBlank()) append("\n").append(node.note)
                append("\nSource: Encrypted Knowledge Graph (").append(node.kind).append(")")
                append("\n\n")
            }
        }.take(MAX_CONTEXT_CHARS)
        return ContextResult(true, contextText, citations)
    }

    companion object {
        const val DEFAULT_HIT_LIMIT = 6
        const val MAX_QUERY_CHARS = 300
        const val MAX_CONTEXT_CHARS = 8_000
    }
}
