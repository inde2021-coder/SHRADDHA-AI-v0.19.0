package `in`.shraddha.ai.future

import android.content.Context
import `in`.shraddha.ai.brain.SecureMemoryVault
import org.json.JSONArray

/**
 * Opt-in user-curated knowledge graph persisted in its own Android-Keystore encrypted slot.
 * It is local-only; no inferred sensitive traits and no automatic cloud upload.
 */
class PersistentKnowledgeGraph @JvmOverloads constructor(
    context: Context,
    private val vault: SecureMemoryVault = SecureMemoryVault(context.applicationContext),
    private val legacyPreferenceName: String = "shraddha_knowledge_graph"
) {
    private val appContext = context.applicationContext
    private val slot = "knowledge_graph_v1"

    fun save(graph: KnowledgeGraph): Result<Unit> = runCatching {
        vault.saveSlot(slot, KnowledgeGraphCodec.encode(graph)).getOrThrow()
    }

    /** Searches only after loading the existing Android-Keystore encrypted graph. */
    fun search(query: String, limit: Int = 10): Result<List<KnowledgeNode>> =
        load().map { graph -> KnowledgeGraphSemanticSearch.search(graph, query, limit) }

    fun load(): Result<KnowledgeGraph> = runCatching {
        val payload = vault.loadSlot(slot).getOrThrow()
        val legacyPrefs = appContext.getSharedPreferences(legacyPreferenceName, Context.MODE_PRIVATE)
        if (payload.isNotBlank()) {
            val restored = KnowledgeGraphCodec.decode(payload)
            // A prior migration may have committed encrypted data but failed to purge its plaintext source.
            if (legacyPrefs.contains("nodes")) {
                check(legacyPrefs.edit().remove("nodes").commit()) {
                    "Encrypted graph is available but legacy plaintext cleanup failed."
                }
            }
            return@runCatching restored
        }
        val legacy = JSONArray(legacyPrefs.getString("nodes", "[]") ?: "[]")
        val graph = KnowledgeGraph()
        require(legacy.length() <= KnowledgeGraph.MAX_NODES) { "Legacy graph exceeds the current memory limit; export it before migration." }
        for (i in 0 until legacy.length()) {
            val item = legacy.getJSONObject(i)
            val updatedAt = item.optLong("updatedAt", item.optLong("updated", System.currentTimeMillis()))
                .takeIf { it > 0L } ?: System.currentTimeMillis()
            graph.upsert(KnowledgeNode(item.optString("id").ifBlank { "legacy-$i" }, item.optString("label"),
                item.optString("kind", "Note"), item.optString("note"), updatedAt))
        }
        if (legacy.length() > 0) {
            vault.saveSlot(slot, KnowledgeGraphCodec.encode(graph)).getOrThrow()
            check(legacyPrefs.edit().remove("nodes").commit()) { "Encrypted graph saved but legacy cleanup failed" }
        }
        graph
    }

    fun clear(): Boolean {
        val encryptedCleared = vault.clearSlot(slot)
        val legacyCleared = appContext.getSharedPreferences(legacyPreferenceName, Context.MODE_PRIVATE)
            .edit().remove("nodes").commit()
        return encryptedCleared && legacyCleared
    }
}
