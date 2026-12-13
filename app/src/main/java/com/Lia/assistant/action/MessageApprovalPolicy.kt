package com.Lia.assistant.action

/** Approval is valid only for the exact resolved recipient and exact message body. */
object MessageApprovalPolicy {
    fun isValidE164(value: String): Boolean = Regex("^\\+[1-9]\\d{7,14}$").matches(value)

    fun isValidEmail(value: String): Boolean {
        if (value.length !in 3..254 || value.any { it.isWhitespace() || it.code < 33 }) return false
        val parts = value.split("@")
        if (parts.size != 2) return false
        val local = parts[0]
        val domain = parts[1]
        if (local.length !in 1..64 || local.startsWith(".") || local.endsWith(".") || local.contains("..")) return false
        if (!Regex("^[A-Za-z0-9._%+-]+$").matches(local)) return false
        val labels = domain.split(".")
        if (labels.size < 2 || labels.any { it.isEmpty() || it.length > 63 }) return false
        if (labels.any { !Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?$").matches(it) }) return false
        return labels.last().length >= 2
    }

    fun isValidRecipient(channel: String, value: String): Boolean = when (channel) {
        "sms", "whatsapp" -> isValidE164(value)
        "email" -> isValidEmail(value)
        else -> false
    }

    fun isApproved(
        actualRecipient: String,
        actualMessage: String,
        userConfirmed: Boolean,
        approvedRecipient: String,
        approvedMessage: String
    ): Boolean {
        if (!userConfirmed) return false
        if (actualRecipient.isBlank() || actualMessage.isBlank()) return false
        return approvedRecipient == actualRecipient && approvedMessage == actualMessage
    }
}
