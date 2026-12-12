package `in`.shraddha.ai.brain

import org.json.JSONArray
import org.json.JSONObject

data class ChatHistoryMessage(
    val id: String,
    val text: String,
    val isUser: Boolean,
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class ChatHistoryConversation(
    val id: String,
    val title: String,
    val preview: String,
    val updatedAt: Long,
    val messages: List<ChatHistoryMessage>
)

/**
 * Encrypted, bounded conversation archive. Full transcripts stay on this device;
 * no cloud sync or provider upload is performed by this store.
 */
class ChatHistoryStore(context: android.content.Context) {
    private val store = EncryptedFeatureStore(context.applicationContext)

    fun loadAll(): Result<List<ChatHistoryConversation>> = runCatching {
        store.getAllWithPrefixes(setOf(PREFIX)).getOrThrow()
            .values
            .filter { it.isNotBlank() }
            .map(::decode)
            .sortedByDescending { it.updatedAt }
            .take(MAX_CONVERSATIONS)
    }

    fun load(id: String): Result<ChatHistoryConversation?> = runCatching {
        validateId(id)
        val raw = store.get(key(id)).getOrThrow()
        if (raw.isBlank()) null else decode(raw).also { require(it.id == id) { "Conversation ID does not match its encrypted record." } }
    }

    @Synchronized
    fun save(conversation: ChatHistoryConversation): Result<Unit> = runCatching {
        validate(conversation)
        val all = store.getAllWithPrefixes(setOf(PREFIX)).getOrThrow()
            .values.filter { it.isNotBlank() }.map(::decode)
        val retained = (all.filterNot { it.id == conversation.id } + conversation)
            .sortedByDescending { it.updatedAt }
            .take(MAX_CONVERSATIONS)
        val retainedIds = retained.map { it.id }.toSet()
        val oldKeys = store.getAllWithPrefixes(setOf(PREFIX)).getOrThrow().keys
        val values = retained.associate { item -> key(item.id) to encodeWithinStorageLimit(item) }
        store.putAllAndRemove(values, oldKeys - retainedIds.map(::key).toSet()).getOrThrow()
    }

    @Synchronized
    fun delete(id: String): Result<Unit> = runCatching {
        validateId(id)
        val key = key(id)
        val exists = store.get(key).getOrThrow().isNotBlank()
        if (exists) check(store.remove(key)) { "Could not delete the selected conversation." }
    }

    @Synchronized
    fun deleteAll(): Result<Unit> = runCatching {
        val keys = store.getAllWithPrefixes(setOf(PREFIX)).getOrThrow().keys
        if (keys.isNotEmpty()) store.putAllAndRemove(emptyMap(), keys).getOrThrow()
    }

    private fun validate(conversation: ChatHistoryConversation) {
        validateId(conversation.id)
        require(conversation.title.isNotBlank() && conversation.title.length <= MAX_TITLE_CHARS)
        require(conversation.preview.length <= MAX_PREVIEW_CHARS)
        require(conversation.updatedAt > 0L)
        require(conversation.messages.isNotEmpty() && conversation.messages.size <= MAX_MESSAGES)
        require(conversation.messages.map { it.id }.distinct().size == conversation.messages.size)
        var total = 0
        conversation.messages.forEach { message ->
            require(message.id.isNotBlank() && message.id.length <= 80)
            require(message.text.length <= MAX_MESSAGE_CHARS)
            require(message.timestamp > 0L)
            total += message.text.length
            require(total <= MAX_TOTAL_CHARS) { "Conversation transcript exceeds the local history size limit." }
        }
    }

    private fun encodeWithinStorageLimit(conversation: ChatHistoryConversation): String {
        var messages = conversation.messages
        var candidate = conversation.copy(messages = messages)
        var encoded = encode(candidate)
        while (encoded.length > MAX_RECORD_CHARS && messages.size > 1) {
            messages = messages.drop(1)
            candidate = conversation.copy(messages = messages)
            encoded = encode(candidate)
        }
        require(encoded.length <= MAX_RECORD_CHARS) {
            "Conversation transcript cannot fit in the encrypted local history record."
        }
        return encoded
    }

    private fun encode(conversation: ChatHistoryConversation): String = JSONObject()
        .put("schema", SCHEMA)
        .put("id", conversation.id)
        .put("title", conversation.title)
        .put("preview", conversation.preview)
        .put("updatedAt", conversation.updatedAt)
        .put("messages", JSONArray().apply {
            conversation.messages.forEach { message ->
                put(JSONObject()
                    .put("id", message.id)
                    .put("text", message.text)
                    .put("isUser", message.isUser)
                    .put("isError", message.isError)
                    .put("timestamp", message.timestamp))
            }
        }).toString()

    private fun decode(raw: String): ChatHistoryConversation {
        val json = JSONObject(raw)
        require(json.optInt("schema", -1) == SCHEMA) { "Unsupported encrypted chat-history version." }
        val rows = json.optJSONArray("messages") ?: error("Encrypted conversation messages are missing.")
        require(rows.length() in 1..MAX_MESSAGES) { "Encrypted conversation message count is invalid." }
        val messages = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: error("Encrypted conversation message is invalid.")
            ChatHistoryMessage(
                id = row.getString("id"),
                text = row.getString("text"),
                isUser = row.getBoolean("isUser"),
                isError = row.optBoolean("isError", false),
                timestamp = row.optLong("timestamp", 0L)
            )
        }
        val conversation = ChatHistoryConversation(
            id = json.getString("id"),
            title = json.getString("title"),
            preview = json.optString("preview"),
            updatedAt = json.optLong("updatedAt", 0L),
            messages = messages
        )
        validate(conversation)
        return conversation
    }

    private fun validateId(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{8,80}"))) { "Conversation ID is invalid." }
    }

    private fun key(id: String) = PREFIX + id

    companion object {
        private const val PREFIX = "chat_history_"
        private const val SCHEMA = 1
        private const val MAX_CONVERSATIONS = 50
        private const val MAX_MESSAGES = 200
        private const val MAX_MESSAGE_CHARS = 12_000
        private const val MAX_TOTAL_CHARS = 80_000
        private const val MAX_TITLE_CHARS = 120
        private const val MAX_PREVIEW_CHARS = 240
        private const val MAX_RECORD_CHARS = 95_000
    }
}
