package `in`.shraddha.ai.future

/**
 * Process-local, one-shot handoff. The suggestion is only placed in the chat
 * composer for user review; it is never submitted automatically.
 */
object ProactiveConversationHandoff {
    @Volatile private var pendingPrompt: String? = null

    fun offer(prompt: String): Boolean {
        val safe = prompt.trim()
        if (safe.isBlank() || safe.length > 1_200) return false
        pendingPrompt = safe
        return true
    }

    fun consume(): String? {
        val value = pendingPrompt
        pendingPrompt = null
        return value
    }
}
