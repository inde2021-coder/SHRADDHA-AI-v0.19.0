package com.Lia.assistant.ui.navigation

import androidx.compose.runtime.mutableStateOf

/** In-process one-shot handoff from an authenticated paired desktop to the chat UI. */
object ProactiveConversationHandoff {
    val pendingPrompt = mutableStateOf<String?>(null)

    fun offer(prompt: String) {
        val safe = prompt.trim().take(1200)
        if (safe.isNotBlank()) pendingPrompt.value = safe
    }

    fun consume(): String? = pendingPrompt.value.also { pendingPrompt.value = null }
}
