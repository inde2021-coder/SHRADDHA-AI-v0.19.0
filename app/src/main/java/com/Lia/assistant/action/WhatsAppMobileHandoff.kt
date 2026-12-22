package com.Lia.assistant.action

import java.net.URI

/**
 * Android handoff entry point for the existing reviewed WhatsApp composer.
 * This only opens the installed WhatsApp app with a prefilled draft; the user
 * must inspect the recipient/message and press Send inside WhatsApp.
 */
object WhatsAppMobileHandoff {
    const val COMPOSE_URI = "shraddha://whatsapp/compose"

    fun isComposeDeepLink(raw: String?): Boolean {
        if (raw.isNullOrBlank() || raw.length > 256) return false
        return runCatching {
            val uri = URI(raw)
            uri.scheme == "shraddha" &&
                uri.host == "whatsapp" &&
                uri.path == "/compose" &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                uri.rawUserInfo == null &&
                uri.port == -1
        }.getOrDefault(false)
    }
}
