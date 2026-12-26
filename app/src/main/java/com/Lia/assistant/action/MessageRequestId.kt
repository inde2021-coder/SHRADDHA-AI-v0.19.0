package com.Lia.assistant.action

import java.security.MessageDigest

/**
 * Stable, privacy-minimized idempotency key for an exact message intent.
 * Reopening the review screen or restarting the app cannot mint a new key
 * for the same channel, recipient and body.
 */
object MessageRequestId {
    private const val HEX = "0123456789abcdef"

    fun forExactMessage(channel: String, recipient: String, exactBody: String): String {
        require(MessageApprovalPolicy.isValidRecipient(channel, recipient))
        require(exactBody.isNotBlank() && exactBody.length <= 4000)
        val canonical = channel + "\u0000" + recipient + "\u0000" + exactBody
        val encoded = canonical.toByteArray(Charsets.UTF_8)
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
            try {
                digest.joinToString("") { byte ->
                    val value = byte.toInt() and 0xff
                    HEX[value ushr 4].toString() + HEX[value and 0x0f]
                }
            } finally {
                digest.fill(0)
            }
        } finally {
            encoded.fill(0)
        }
    }
}
