package `in`.shraddha.ai.operator

import java.util.Locale

/**
 * App-specific proof rules for external message delivery.
 *
 * A relay acknowledgement, tap result, toast, or composer value is not delivery proof.
 * The policy accepts only fresh evidence visible in the target application itself.
 */
internal object ExternalActionEvidencePolicy {
    enum class Provider { WHATSAPP, INSTAGRAM, EMAIL, UNSUPPORTED }

    fun provider(packageName: String): Provider = when (packageName.lowercase(Locale.ROOT)) {
        "com.whatsapp", "com.whatsapp.w4b" -> Provider.WHATSAPP
        "com.instagram.android" -> Provider.INSTAGRAM
        "com.google.android.gm", "com.microsoft.office.outlook",
        "com.samsung.android.email.provider", "com.android.email" -> Provider.EMAIL
        else -> Provider.UNSUPPORTED
    }

    fun verifyMessageDelivery(
        before: ScreenSnapshot,
        after: ScreenSnapshot,
        expectedMessage: String,
        expectedRecipient: String
    ): Boolean {
        val provider = provider(before.packageName)
        if (provider == Provider.UNSUPPORTED || after.packageName != before.packageName || after.capturedAt <= before.capturedAt) return false
        val message = normalize(expectedMessage)
        val recipient = normalize(expectedRecipient)
        if (message.isBlank() || recipient.isBlank()) return false

        val beforeRecipient = exactNonEditableMatches(before, recipient)
        val afterRecipient = exactNonEditableMatches(after, recipient)
        if (beforeRecipient != 1 || afterRecipient != 1) return false

        val priorMessageCopies = messageCopies(before, message)
        val deliveredMessageCopies = messageCopies(after, message)
        val outgoingMessageCopies = outgoingMessageCopies(after, message)
        val composerContainsMessage = after.elements.any {
            !it.password && it.editable && contains(it, message)
        }
        // A newly visible copy alone could be an incoming message. Require an
        // outgoing/sent marker on that same message element before reporting success.
        if (priorMessageCopies != 0 || deliveredMessageCopies != 1 ||
            outgoingMessageCopies != 1 || composerContainsMessage) return false

        return when (provider) {
            Provider.WHATSAPP, Provider.INSTAGRAM -> true
            Provider.EMAIL -> {
                // Email requires the Sent view, not just a transient "sent" toast.
                val sentViewVisible = after.elements.any { element ->
                    !element.password && !element.editable &&
                        listOf(element.text, element.description).any {
                            normalize(it) in setOf("sent", "sent mail", "भेजे गए", "प्रेषित")
                        }
                }
                sentViewVisible
            }
            Provider.UNSUPPORTED -> false
        }
    }

    private fun exactNonEditableMatches(snapshot: ScreenSnapshot, expected: String): Int =
        snapshot.elements.count { element ->
            !element.password && !element.editable &&
                listOf(element.text, element.description).any { normalize(it) == expected }
        }

    private fun messageCopies(snapshot: ScreenSnapshot, expected: String): Int =
        snapshot.elements.count { element ->
            !element.password && !element.editable && contains(element, expected)
        }

    private fun outgoingMessageCopies(snapshot: ScreenSnapshot, expected: String): Int =
        snapshot.elements.count { element ->
            if (element.password || element.editable || !contains(element, expected)) return@count false
            // Delivery state must come from accessibility metadata, not the message body.
            // Otherwise a user-authored message such as "I sent it" can impersonate a
            // platform delivery marker and produce a false success.
            val metadata = listOf(element.description, element.hintText, element.text)
                // Ignore every accessibility field that also contains the message body.
                // This prevents a body such as "I sent it" from impersonating status text
                // regardless of whether Android exposes it as text, contentDescription or hint.
                .filterNot { normalize(it).contains(expected) }
                .joinToString(" ") { normalize(it) }
            listOf(
                // Sender attribution ("You:") is not proof that the provider accepted
                // the message. Require an explicit provider status instead.
                Regex("(^|[^a-z])sent([^a-z]|$)"),
                Regex("(^|[^a-z])delivered([^a-z]|$)"),
                Regex("(^|[^a-z])read([^a-z]|$)"),
                Regex("भेजा"),
                Regex("प्रेषित")
            ).any { it.containsMatchIn(metadata) }
        }

    private fun contains(element: ScreenElement, expected: String): Boolean =
        listOf(element.text, element.description, element.hintText)
            .any { normalize(it).contains(expected) }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}
