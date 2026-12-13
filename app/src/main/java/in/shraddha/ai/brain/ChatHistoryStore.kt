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

    fun loadAll(): Result<List<ChatHistoryConversation>> = synchronized(storageLock) {
        runCatching {
            decodeValidRecords(readDecryptableRecords())
                .sortedByDescending { it.updatedAt }
                .take(MAX_CONVERSATIONS)
        }
    }

    fun load(id: String): Result<ChatHistoryConversation?> = synchronized(storageLock) {
        runCatching {
            validateId(id)
            val raw = store.get(key(id)).getOrThrow()
            if (raw.isBlank()) null else decode(raw).also {
                require(it.id == id) { "Conversation ID does not match its encrypted record." }
            }
        }
    }

    fun save(conversation: ChatHistoryConversation): Result<Unit> = synchronized(storageLock) {
        runCatching {
            validate(conversation)
            // Read the archive once. Invalid old records are excluded rather than allowing
            // one damaged transcript to block every future save.
            val existingKeys = store.getKeysWithPrefixes(setOf(PREFIX)).getOrThrow()
            // Decrypt records independently: one damaged ciphertext must not hide every
            // other conversation or prevent unrelated conversations from being saved.
            val existing = existingKeys.mapNotNull { recordKey ->
                store.get(recordKey).getOrNull()?.let { recordKey to it }
            }.toMap()
            // Never replace a damaged record merely because its ID matches a new save.
            // The user must explicitly delete that conversation after reviewing the issue.
            val sameIdRaw = existing[key(conversation.id)]
            require(sameIdRaw != null || key(conversation.id) !in existingKeys) {
                "The existing encrypted conversation is damaged; refusing to overwrite it."
            }
            if (sameIdRaw != null) {
                val sameIdRecord = sameIdRaw.takeIf { it.isNotBlank() }
                    ?.let { raw -> runCatching { decode(raw) }.getOrNull() }
                require(sameIdRecord != null && sameIdRecord.id == conversation.id) {
                    "The existing encrypted conversation is damaged; refusing to overwrite it."
                }
                // Chat replies can finish out of order. An older snapshot must never
                // overwrite a newer transcript that was already committed for this ID.
                if (sameIdRecord.updatedAt > conversation.updatedAt) return@runCatching
                if (sameIdRecord.updatedAt == conversation.updatedAt &&
                    sameIdRecord.messages != conversation.messages
                ) {
                    // Millisecond timestamps can collide when two replies/snapshots are
                    // committed in the same tick. Accept only an append-only extension;
                    // a stale or divergent snapshot must not erase messages already saved.
                    val existingMessages = sameIdRecord.messages
                    val incomingMessages = conversation.messages
                    val isAppendOnly = incomingMessages.size > existingMessages.size &&
                        incomingMessages.take(existingMessages.size) == existingMessages
                    require(isAppendOnly) {
                        "Conflicting conversation snapshots share the same update timestamp; refusing to overwrite the saved transcript."
                    }
                }
            }
            val all = decodeValidRecords(existing)
            val retained = (all.filterNot { it.id == conversation.id } + conversation)
                .sortedByDescending { it.updatedAt }
                .take(MAX_CONVERSATIONS)
            val retainedKeys = retained.map { key(it.id) }.toSet()
            val values = retained.associate { item -> key(item.id) to encodeWithinStorageLimit(item) }
            // Remove only valid, decoded records that were evicted by the retention limit.
            // Malformed/unknown records are preserved for recovery instead of silently lost.
            val validKeys = all.map { key(it.id) }.toSet()
            store.putAllAndRemove(values, validKeys - retainedKeys).getOrThrow()
        }
    }

    fun delete(id: String): Result<Unit> = synchronized(storageLock) {
        runCatching {
            validateId(id)
            // Deletion is a recovery operation: do not decrypt first. A damaged ciphertext
            // must remain removable even when its contents can no longer be opened.
            check(store.remove(key(id))) { "Could not delete the selected conversation." }
        }
    }

    fun deleteAll(): Result<Unit> = synchronized(storageLock) {
        runCatching {
            // Clear by namespace directly instead of reading/decrypting every transcript.
            // One corrupt record must never prevent the user from clearing local history.
            check(store.removeAllWithPrefix(PREFIX)) { "Could not clear encrypted conversation history." }
        }
    }

    private fun readDecryptableRecords(): Map<String, String> =
        store.getKeysWithPrefixes(setOf(PREFIX)).getOrThrow().mapNotNull { recordKey ->
            store.get(recordKey).getOrNull()?.let { recordKey to it }
        }.toMap()

    private fun decodeValidRecords(records: Map<String, String>): List<ChatHistoryConversation> =
        records.mapNotNull { (recordKey, raw) ->
            if (raw.isBlank()) return@mapNotNull null
            runCatching {
                decode(raw).also { require(recordKey == key(it.id)) }
            }.getOrNull()
        }

    private fun validate(conversation: ChatHistoryConversation) {
        validateId(conversation.id)
        require(conversation.title.isNotBlank() && isSafeHistoryText(conversation.title, MAX_TITLE_CHARS))
        require(isSafeHistoryText(conversation.preview, MAX_PREVIEW_CHARS))
        require(conversation.updatedAt > 0L)
        require(conversation.messages.isNotEmpty() && conversation.messages.size <= MAX_MESSAGES)
        require(conversation.messages.map { it.id }.distinct().size == conversation.messages.size)
        var total = 0
        conversation.messages.forEach { message ->
            require(message.id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
            require(isSafeHistoryText(message.text, MAX_MESSAGE_CHARS))
            require(message.timestamp > 0L)
            total += message.text.length
            require(total <= MAX_TOTAL_CHARS) { "Conversation transcript exceeds the local history size limit." }
        }
    }

    private fun isSafeHistoryText(value: String, maxLength: Int): Boolean =
        value.length <= maxLength && value.none { character ->
            val type = Character.getType(character.code)
            (type == Character.CONTROL.toInt() &&
                character !in charArrayOf('\\n', '\\r', '\\t')) ||
                (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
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
        // Every store instance shares this lock because Compose creates short-lived
        // ChatHistoryStore wrappers for load, save and delete operations.
        private val storageLock = Any()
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
