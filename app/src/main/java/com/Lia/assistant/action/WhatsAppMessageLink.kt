package com.Lia.assistant.action

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Builds an official personal WhatsApp click-to-chat URL without a Business API. */
object WhatsAppMessageLink {
    fun build(e164Recipient: String, exactMessage: String): String {
        require(MessageApprovalPolicy.isValidRecipient("whatsapp", e164Recipient))
        require(exactMessage.isNotBlank() && exactMessage.length <= 4000)
        val digits = e164Recipient.removePrefix("+")
        val encodedMessage = URLEncoder.encode(exactMessage, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "https://wa.me/$digits?text=$encodedMessage"
    }
}
