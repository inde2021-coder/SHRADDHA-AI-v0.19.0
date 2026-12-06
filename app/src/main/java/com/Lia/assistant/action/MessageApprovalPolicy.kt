package com.Lia.assistant.action

/** Approval is valid only for the exact resolved recipient and exact message body. */
object MessageApprovalPolicy {
    fun isValidE164(value: String): Boolean = Regex("^\\\\+[1-9]\\\\d{7,14}$").matches(value)

    fun isValidEmail(value: String): Boolean = Regex(
        """^(?=.{3,254}$)(?=.{1,64}@)[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$"""
    ).matches(value)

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
