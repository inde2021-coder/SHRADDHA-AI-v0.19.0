package `in`.shraddha.ai.future

import android.content.Context
import okhttp3.Call
import java.util.concurrent.ConcurrentHashMap

/** Tracks synchronous cloud calls so consent revocation can cancel them immediately. */
object OnlineAiRequestRegistry {
    private val lock = Any()
    private val active = ConcurrentHashMap.newKeySet<Call>()

    fun <T> execute(context: Context, call: Call, block: (Call) -> T): T {
        synchronized(lock) {
            OnlineAiConsent.requireAllowed(context)
            active.add(call)
        }
        try {
            return block(call)
        } finally {
            synchronized(lock) { active.remove(call) }
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            active.toList().forEach { runCatching { it.cancel() } }
            active.clear()
        }
    }
}
