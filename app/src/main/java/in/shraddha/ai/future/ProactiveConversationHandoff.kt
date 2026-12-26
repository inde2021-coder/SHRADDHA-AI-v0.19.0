package `in`.shraddha.ai.future

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Process-local, one-shot handoff. The suggestion is only placed in the chat
 * composer for user review; it is never submitted automatically.
 */
object ProactiveConversationHandoff {
    @Volatile private var pendingPrompt: String? = null
    var openChatRequested by mutableStateOf(false)
        private set

    fun requestChatOpen() { openChatRequested = true }
    fun consumeChatOpenRequest() { openChatRequested = false }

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
