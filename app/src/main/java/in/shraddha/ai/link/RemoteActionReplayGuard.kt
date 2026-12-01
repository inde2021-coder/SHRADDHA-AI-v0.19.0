package `in`.shraddha.ai.link

import android.os.SystemClock
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded replay guard for end-to-end remote actions.
 * Durable receipts are scoped to the mutually verified E2E fingerprint. They remain
 * valid for that key epoch's lifetime; a new fingerprint starts a new cryptographic epoch.
 */
class RemoteActionReplayGuard(
    maxEntries: Int = 4096,
    private val ttlMs: Long = 10 * 60 * 1000L,
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val capacity = maxEntries.coerceIn(1, 8192)
    private val lock = Any()
    private val seen = LinkedHashMap<String, Long>()

    fun claim(peerId: String, actionId: String): Boolean {
        if (!peerId.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
            !actionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) || ttlMs <= 0L
        ) return false

        synchronized(lock) {
            val now = nowMs()
            val iterator = seen.entries.iterator()
            while (iterator.hasNext()) {
                val age = now - iterator.next().value
                if (age >= ttlMs || age < 0L) iterator.remove()
            }
            val key = "$peerId|$actionId"
            if (seen.containsKey(key) || seen.size >= capacity) return false
            seen[key] = now
            return true
        }
    }

    /**
     * Commit an inbound action ID before dispatch. A receipt is not time-expired while
     * its E2E key fingerprint remains active, so replaying captured ciphertext after
     * the former 10-minute TTL cannot execute the action again. A newly verified key
     * fingerprint safely starts a new replay epoch.
     */
    fun claimPersisted(context: Context, peerId: String, actionId: String, keyFingerprint: String): Boolean {
        if (!peerId.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
            !actionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) ||
            !keyFingerprint.matches(Regex("(?:[A-F0-9]{4}-){7}[A-F0-9]{4}"))
        ) return false

        synchronized(persistedClaimsLock) {
            val prefs = context.applicationContext.getSharedPreferences(
                "shraddha_remote_action_replay", Context.MODE_PRIVATE
            )
            val raw = prefs.getString("claims_v2", "[]") ?: return false
            if (raw.length > 1_000_000) return false
            val claims = mutableListOf<Triple<String, String, String>>()
            try {
                val array = JSONArray(raw)
                if (array.length() > capacity) return false
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: return false
                    val peer = item.optString("peer")
                    val fingerprint = item.optString("fingerprint")
                    val id = item.optString("action")
                    if (!peer.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
                        !fingerprint.matches(Regex("(?:[A-F0-9]{4}-){7}[A-F0-9]{4}")) ||
                        !id.matches(Regex("[A-Za-z0-9_-]{12,64}"))
                    ) return false
                    // Receipts from a previous verified key epoch for this peer are
                    // no longer decryptable with the current key and can be discarded.
                    if (peer == peerId && fingerprint != keyFingerprint) continue
                    claims += Triple(peer, fingerprint, id)
                }
            } catch (_: Exception) {
                // Corrupt replay state must never silently reset the duplicate barrier.
                return false
            }

            // Keep legacy v1 receipts as a permanent duplicate barrier during upgrade.
            // They lack a key fingerprint, so conservatively block their peer/action pair
            // instead of silently reopening a replay window on the first v2 launch.
            val legacyRaw = prefs.getString("claims_v1", "[]") ?: return false
            if (legacyRaw.length > 1_000_000) return false
            try {
                val legacy = JSONArray(legacyRaw)
                if (legacy.length() > capacity) return false
                for (index in 0 until legacy.length()) {
                    val item = legacy.optJSONObject(index) ?: return false
                    val peer = item.optString("peer")
                    val id = item.optString("action")
                    val claimedAt = item.optLong("at", Long.MIN_VALUE)
                    if (!peer.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
                        !id.matches(Regex("[A-Za-z0-9_-]{12,64}")) || claimedAt <= 0L
                    ) return false
                    if (peer == peerId && id == actionId) return false
                }
            } catch (_: Exception) {
                return false
            }

            if (claims.any { it.first == peerId && it.second == keyFingerprint && it.third == actionId }) {
                return false
            }
            if (claims.size >= capacity) return false
            claims += Triple(peerId, keyFingerprint, actionId)
            val next = JSONArray().apply {
                claims.forEach { (peer, fingerprint, action) ->
                    put(JSONObject().put("peer", peer).put("fingerprint", fingerprint).put("action", action))
                }
            }
            return prefs.edit().putString("claims_v2", next.toString()).commit()
        }
    }

    fun size(): Int = synchronized(lock) { seen.size }

    private companion object {
        /** Process-wide lock for the durable SharedPreferences replay transaction. */
        val persistedClaimsLock = Any()
    }
}
