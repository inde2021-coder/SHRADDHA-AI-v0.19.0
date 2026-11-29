package `in`.shraddha.ai.future

import android.content.Context
import okhttp3.Call
import java.util.concurrent.ConcurrentHashMap

/** Tracks cloud HTTP calls so consent revocation can cancel in-flight requests. */
object OnlineAiRequestRegistry {
    private val lock = Any()
    private val active = ConcurrentHashMap.newKeySet<Call>()

    fun register(context: Context, call: Call) {
        synchronized(lock) {
            OnlineAiConsent.requireAllowed(context)
            active.add(call)
        }
    }

    fun unregister(call: Call) {
        synchronized(lock) { active.remove(call) }
    }

    inline fun <T> execute(context: Context, call: Call, block: (Call) -> T): T {
        register(context, call)
        try {
            return block(call)
        } finally {
            unregister(call)
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            active.toList().forEach { runCatching { it.cancel() } }
            active.clear()
        }
    }
}
