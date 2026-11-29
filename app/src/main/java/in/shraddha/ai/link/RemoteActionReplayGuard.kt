package `in`.shraddha.ai.link

import android.os.SystemClock
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded, process-local replay guard for end-to-end remote actions.
 * Action IDs are scoped to the authenticated peer and expire after the session grace window.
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
            if (seen.containsKey(key)) return false
            // Fail closed at capacity. Evicting a prior action ID would make a
            // still-valid captured ciphertext executable again within the TTL.
            if (seen.size >= capacity) return false
            seen[key] = now
            return true
        }
    }


    /**
     * Durable replay claim for inbound E2E actions. The ID is committed before the
     * action callback is invoked, so process death cannot reopen the same replay window.
     * Wall-clock rollback fails closed instead of expiring claims prematurely.
     */
    fun claimPersisted(context: Context, peerId: String, actionId: String): Boolean {
        if (!peerId.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
            !actionId.matches(Regex("[A-Za-z0-9_-]{12,64}")) || ttlMs <= 0L
        ) return false
        // Shared across guard instances: multiple managers in the same Android
        // process must serialize the read-check-commit transaction. An instance-local
        // lock allowed two independently-created guards to accept the same action ID.
        synchronized(persistedClaimsLock) {
            val prefs = context.applicationContext.getSharedPreferences(
                "shraddha_remote_action_replay", Context.MODE_PRIVATE
            )
            val raw = prefs.getString("claims_v1", "[]") ?: return false
            if (raw.length > 1_000_000) return false
            val now = System.currentTimeMillis()
            val claims = mutableListOf<Pair<String, Long>>()
            try {
                val array = JSONArray(raw)
                if (array.length() > capacity) return false
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: return false
                    val peer = item.optString("peer")
                    val id = item.optString("action")
                    val claimedAt = item.optLong("at", Long.MIN_VALUE)
                    if (!peer.matches(Regex("[A-Za-z0-9_-]{1,80}")) ||
                        !id.matches(Regex("[A-Za-z0-9_-]{12,64}")) || claimedAt <= 0L
                    ) return false
                    val age = now - claimedAt
                    // A clock rollback makes age negative. Do not discard old claims:
                    // reject this new action until the clock is trustworthy again.
                    if (age < 0L) return false
                    if (age < ttlMs) claims += (peer + "|" + id) to claimedAt
                }
            } catch (_: Exception) {
                // Corrupt replay state must never silently reset the duplicate barrier.
                return false
            }
            val key = "$peerId|$actionId"
            if (claims.any { it.first == key }) return false
            if (claims.size >= capacity) return false
            claims += key to now
            val next = JSONArray().apply {
                claims.forEach { (claimKey, timestamp) ->
                    val separator = claimKey.indexOf('|')
                    put(JSONObject().put("peer", claimKey.substring(0, separator))
                        .put("action", claimKey.substring(separator + 1)).put("at", timestamp))
                }
            }
            return prefs.edit().putString("claims_v1", next.toString()).commit()
        }
    }

    fun size(): Int = synchronized(lock) { seen.size }

    private companion object {
        /** Process-wide lock for the durable SharedPreferences replay transaction. */
        val persistedClaimsLock = Any()
    }
}
