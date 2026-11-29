package com.Lia.assistant.action

import java.security.MessageDigest

/**
 * Stable, privacy-minimized idempotency key for an exact message intent.
 * Reopening the review screen or restarting the app cannot mint a new key
 * for the same channel, recipient and body.
 */
object MessageRequestId {
    fun forExactMessage(channel: String, recipientE164: String, exactBody: String): String {
        require(channel == "sms" || channel == "whatsapp")
        require(MessageApprovalPolicy.isValidE164(recipientE164))
        require(exactBody.isNotBlank() && exactBody.length <= 4000)
        val canonical = channel + "\u0000" + recipientE164 + "\u0000" + exactBody
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
