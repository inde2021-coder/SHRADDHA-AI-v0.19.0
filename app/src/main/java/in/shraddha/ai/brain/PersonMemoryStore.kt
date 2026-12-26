package `in`.shraddha.ai.brain

import `in`.shraddha.ai.accessibility.SensitiveFieldDetector
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Consent-gated, device-local People Memory.
 *
 * Stores only details explicitly supplied by the user/person. It does not perform face
 * recognition, speaker identification, biometric matching, background recording or cloud sync.
 */
class PersonMemoryStore @JvmOverloads constructor(
    context: Context,
    private val encrypted: EncryptedFeatureStore = EncryptedFeatureStore(context.applicationContext)
) {
    data class Person(
        val id: String,
        val name: String,
        val relationship: String,
        val notes: String,
        val consentedAt: Long,
        val updatedAt: Long
    )

    private val longNumericIdentifier = Regex("(?<!\\d)\\d{4,20}(?!\\d)")
    private val emailAddress = Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b")

    private fun hasUnsafeFormat(value: String): Boolean = value.any { character ->
        Character.getType(character.code) == Character.FORMAT.toInt() &&
            character.code != 0x200C && character.code != 0x200D
    }

    private fun safeOnlineContextField(value: String, limit: Int): String {
        val bounded = value.take(limit)
        return if (SensitiveFieldDetector.isSensitive(false, listOf(bounded)) ||
            SensitiveFieldDetector.containsPrivateIdentifier(bounded) ||
            longNumericIdentifier.containsMatchIn(bounded) || emailAddress.containsMatchIn(bounded)) "" else bounded
    }

    @Synchronized
    fun save(
        name: String,
        relationship: String = "",
        notes: String = "",
        explicitConsent: Boolean,
        id: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis()
    ): Result<Person> = runCatching {
        require(explicitConsent) { "Person Memory requires explicit permission from the person or their authorized guardian." }
        val cleanName = name.trim()
        val cleanRelationship = relationship.trim()
        val cleanNotes = notes.trim()
        require(cleanName.length in 1..100 && cleanName.none { it.isISOControl() } && !hasUnsafeFormat(cleanName)) {
            "Name must contain 1-100 safe characters."
        }
        require(cleanRelationship.length <= 60 && cleanRelationship.none { it.isISOControl() } && !hasUnsafeFormat(cleanRelationship)) {
            "Relationship must contain at most 60 safe characters."
        }
        require(cleanNotes.length <= 1_000 && cleanNotes.none { it.isISOControl() } && !hasUnsafeFormat(cleanNotes)) {
            "Notes are limited to 1,000 safe characters."
        }
        require(id.matches(Regex("[A-Za-z0-9_-]{8,64}"))) { "Invalid person record ID." }
        require(now > 0L) { "Invalid consent timestamp." }

        val people = readAll().associateBy { it.id }.toMutableMap()
        val existing = people[id]
        require(existing == null || now >= existing.consentedAt) { "Updated time cannot precede the original consent." }
        val person = Person(
            id = id,
            name = cleanName,
            relationship = cleanRelationship,
            notes = cleanNotes,
            consentedAt = existing?.consentedAt ?: now,
            updatedAt = now
        )
        people[id] = person
        require(people.size <= MAX_PEOPLE) { "People Memory is full; delete an old entry first." }
        // A newly added or edited person's notes must not inherit another person's
        // prior cloud-sharing approval. Require the user to review all records again.
        if (encrypted.get(ONLINE_CONTEXT_CONSENT_KEY).getOrThrow().equals("true", ignoreCase = true)) {
            encrypted.put(ONLINE_CONTEXT_CONSENT_KEY, "false").getOrThrow()
        }
        encrypted.put(STORE_KEY, encode(people.values)).getOrThrow()
        person
    }

    @Synchronized
    fun list(): Result<List<Person>> = runCatching {
        readAll().sortedBy { it.name.lowercase() }
    }

    @Synchronized
    fun findById(id: String): Result<Person?> = runCatching {
        require(id.matches(Regex("[A-Za-z0-9_-]{8,64}")))
        readAll().firstOrNull { it.id == id }
    }

    @Synchronized
    fun delete(id: String): Result<Boolean> = runCatching {
        require(id.matches(Regex("[A-Za-z0-9_-]{8,64}")))
        val remaining = readAll().filterNot { it.id == id }
        if (remaining.size == readAll().size) return@runCatching false
        encrypted.put(STORE_KEY, encode(remaining)).getOrThrow()
        true
    }

    @Synchronized
    fun clear(): Result<Unit> = runCatching {
        encrypted.put(ONLINE_CONTEXT_CONSENT_KEY, "false").getOrThrow()
        check(encrypted.remove(STORE_KEY)) { "People Memory could not be cleared." }
    }


    data class RollbackSnapshot(
        val people: List<Person>,
        val onlineAiContextConsent: Boolean
    )

    /** Same-device rollback includes local consent, which portable backups intentionally omit. */
    @Synchronized
    fun snapshotForRollback(): Result<RollbackSnapshot> = runCatching {
        val people = readAll()
        validateBackupRecords(people).getOrThrow()
        RollbackSnapshot(
            people = people,
            onlineAiContextConsent = encrypted.get(ONLINE_CONTEXT_CONSENT_KEY)
                .getOrThrow().equals("true", ignoreCase = true)
        )
    }

    @Synchronized
    fun restoreSnapshotForRollback(snapshot: RollbackSnapshot): Result<Unit> = runCatching {
        validateBackupRecords(snapshot.people).getOrThrow()
        encrypted.putAll(mapOf(
            STORE_KEY to encode(snapshot.people),
            ONLINE_CONTEXT_CONSENT_KEY to snapshot.onlineAiContextConsent.toString()
        )).getOrThrow()
    }

    /** Separate opt-in: saved third-party notes are never sent to cloud AI by default. */
    @Synchronized
    fun setOnlineAiContextConsent(allowed: Boolean): Result<Unit> = runCatching {
        encrypted.put(ONLINE_CONTEXT_CONSENT_KEY, allowed.toString()).getOrThrow()
    }

    @Synchronized
    fun isOnlineAiContextAllowed(): Result<Boolean> = runCatching {
        encrypted.get(ONLINE_CONTEXT_CONSENT_KEY).getOrThrow().equals("true", ignoreCase = true)
    }

    /** Minimal bounded context for an online prompt, available only after separate opt-in. */
    @Synchronized
    fun onlineAiContextSummary(): Result<String> = runCatching {
        if (!isOnlineAiContextAllowed().getOrThrow()) return@runCatching ""
        JSONArray().apply {
            readAll().sortedBy { it.name.lowercase() }.take(20).forEach { person ->
                val safeName = safeOnlineContextField(person.name, 100)
                if (safeName.isNotBlank()) {
                    put(JSONObject()
                        .put("name", safeName)
                        .put("relationship", safeOnlineContextField(person.relationship, 60))
                        .put("notes", safeOnlineContextField(person.notes, 300)))
                }
            }
        }.toString().take(4_000)
    }

    /** Export consented records for an already encrypted, user-initiated backup envelope. */
    @Synchronized
    fun exportForBackup(): Result<List<Person>> = runCatching {
        list().getOrThrow().also { validateBackupRecords(it).getOrThrow() }
    }

    @Synchronized
    fun validateBackupRecords(records: List<Person>): Result<Unit> = runCatching {
        require(records.size <= MAX_PEOPLE) { "Backup contains too many People Memory records." }
        require(records.map { it.id }.distinct().size == records.size) { "Backup contains duplicate People Memory IDs." }
        records.forEach { person ->
            require(person.id.matches(Regex("[A-Za-z0-9_-]{8,64}"))) { "Backup contains an invalid People Memory ID." }
            require(person.name == person.name.trim() && person.name.length in 1..100 &&
                person.name.none { it.isISOControl() } && !hasUnsafeFormat(person.name)) { "Backup contains an invalid People Memory name." }
            require(person.relationship == person.relationship.trim() && person.notes == person.notes.trim() &&
                person.relationship.length <= 60 && person.notes.length <= 1_000 &&
                person.relationship.none { it.isISOControl() } && person.notes.none { it.isISOControl() } &&
                !hasUnsafeFormat(person.relationship) && !hasUnsafeFormat(person.notes)) {
                "Backup contains invalid or oversized People Memory fields."
            }
            require(person.consentedAt > 0L && person.updatedAt >= person.consentedAt) { "Backup contains invalid People Memory consent timestamps." }
        }
    }

    @Synchronized
    fun restoreFromBackup(records: List<Person>): Result<Unit> = runCatching {
        validateBackupRecords(records).getOrThrow()
        // Restored data must be reviewed again before any record can enter an online prompt.
        encrypted.put(ONLINE_CONTEXT_CONSENT_KEY, "false").getOrThrow()
        encrypted.put(STORE_KEY, encode(records)).getOrThrow()
    }

    private fun readAll(): List<Person> {
        val raw = encrypted.get(STORE_KEY).getOrThrow()
        if (raw.isBlank()) return emptyList()
        val array = JSONArray(raw)
        require(array.length() <= MAX_PEOPLE) { "People Memory contains too many records." }
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val person = Person(
                id = item.getString("id"),
                name = item.getString("name"),
                relationship = item.optString("relationship"),
                notes = item.optString("notes"),
                consentedAt = item.getLong("consentedAt"),
                updatedAt = item.getLong("updatedAt")
            )
            require(person.id.matches(Regex("[A-Za-z0-9_-]{8,64}")))
            require(person.name.length in 1..100 && person.relationship.length <= 60 && person.notes.length <= 1_000 &&
                person.name.none { it.isISOControl() } &&
                person.relationship.none { it.isISOControl() } &&
                person.notes.none { it.isISOControl() } &&
                !hasUnsafeFormat(person.name) && !hasUnsafeFormat(person.relationship) && !hasUnsafeFormat(person.notes))
            person
        }.also { records ->
            require(records.map { it.id }.distinct().size == records.size) { "People Memory contains duplicate IDs." }
        }
    }

    private fun encode(people: Collection<Person>): String = JSONArray().apply {
        people.sortedBy { it.id }.forEach { person ->
            put(JSONObject()
                .put("id", person.id)
                .put("name", person.name)
                .put("relationship", person.relationship)
                .put("notes", person.notes)
                .put("consentedAt", person.consentedAt)
                .put("updatedAt", person.updatedAt))
        }
    }.toString()

    private companion object {
        const val STORE_KEY = "people_memory_v1"
        const val ONLINE_CONTEXT_CONSENT_KEY = "people_memory_online_ai_consent_v1"
        const val MAX_PEOPLE = 200
    }
}
