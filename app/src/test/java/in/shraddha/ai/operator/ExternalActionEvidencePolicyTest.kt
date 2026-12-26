package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class ExternalActionEvidencePolicyTest {
    private var captureSequence = 0L
    private fun element(text: String, editable: Boolean = false, description: String = "") = ScreenElement(
        id = text.lowercase().replace(" ", "_"), text = text, description = description,
        className = if (editable) "EditText" else "TextView",
        bounds = Rect(0, 0, 300, 50), clickable = false, editable = editable,
        scrollable = false, password = false
    )

    private fun screen(pkg: String, vararg elements: ScreenElement) = ScreenSnapshot(
        packageName = pkg, activityName = "ConversationActivity",
        capturedAt = ++captureSequence, elements = elements.toList()
    )

    private fun verify(pkg: String, before: ScreenSnapshot, after: ScreenSnapshot) =
        ExternalActionEvidencePolicy.verifyMessageDelivery(before, after, "Hello Rahul", "Rahul")

    @Test fun whatsappRequiresNewConversationItemRecipientAndClearedComposer() {
        val before = screen("com.whatsapp", element("Rahul"), element("Send"))
        val after = screen("com.whatsapp", element("Rahul"), element("Hello Rahul", description = "You • Sent"))
        assertTrue(verify("com.whatsapp", before, after))
        assertFalse(verify("com.whatsapp", before,
            screen("com.whatsapp", element("Rahul"), element("Hello Rahul", editable = true))))
    }

    @Test fun instagramDirectMessageRequiresExplicitProviderDeliveryStatus() {
        val before = screen("com.instagram.android", element("Rahul"))
        val senderAttributionOnly = screen(
            "com.instagram.android", element("Rahul"),
            element("Hello Rahul", description = "You: Hello Rahul")
        )
        // "You:" only attributes the message to the account; it does not prove delivery.
        assertFalse(verify("com.instagram.android", before, senderAttributionOnly))

        val sent = screen(
            "com.instagram.android", element("Rahul"),
            element("Hello Rahul", description = "You • Sent")
        )
        assertTrue(verify("com.instagram.android", before, sent))
    }

    @Test fun emailRequiresSentFolderAndMessageAndRecipientEvidence() {
        val before = screen("com.google.android.gm", element("Rahul"))
        val sent = screen("com.google.android.gm", element("Rahul"), element("Hello Rahul", description = "You • Sent"), element("Sent"))
        assertTrue(verify("com.google.android.gm", before, sent))
        val toastOnly = screen("com.google.android.gm", element("Rahul"), element("Hello Rahul", description = "You • Sent"), element("Message sent"))
        assertFalse(verify("com.google.android.gm", before, toastOnly))
    }

    @Test fun supportedSamsungAndAospEmailAppsRequireTheSameSentFolderEvidence() {
        listOf("com.samsung.android.email.provider", "com.android.email").forEach { pkg ->
            val before = screen(pkg, element("Rahul"))
            val sent = screen(pkg, element("Rahul"),
                element("Hello Rahul", description = "You • Sent"), element("Sent"))
            assertTrue("$pkg must verify only after Sent-folder evidence", verify(pkg, before, sent))
            val toastOnly = screen(pkg, element("Rahul"),
                element("Hello Rahul", description = "You • Sent"), element("Message sent"))
            assertFalse("$pkg must not accept a toast as Sent-folder proof", verify(pkg, before, toastOnly))
        }
    }

    @Test fun rejectsUnknownProviderCrossAppEvidenceAndMissingRecipient() {
        val before = screen("com.example.mail", element("Rahul"))
        val after = screen("com.example.mail", element("Rahul"), element("Hello Rahul", description = "You • Sent"))
        assertFalse(verify("com.example.mail", before, after))
        val whatsappBefore = screen("com.whatsapp", element("Rahul"))
        val otherAppAfter = screen("com.android.systemui", element("Rahul"), element("Hello Rahul", description = "You • Sent"))
        assertFalse(verify("com.whatsapp", whatsappBefore, otherAppAfter))
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            whatsappBefore, after, "Hello Rahul", ""
        ))
    }
    @Test fun incomingMessageWithMatchingBodyIsNotReportedAsOutgoingDelivery() {
        val before = screen("com.whatsapp", element("Rahul"))
        val incoming = screen("com.whatsapp", element("Rahul"), element("Hello Rahul", description = "Rahul • Received"))
        assertFalse(verify("com.whatsapp", before, incoming))
    }

    @Test fun rejectsNonFreshOrReversedTargetSnapshots() {
        val before = screen("com.whatsapp", element("Rahul"))
        val stale = ScreenSnapshot(
            packageName = "com.whatsapp", activityName = "ConversationActivity",
            capturedAt = before.capturedAt, elements = listOf(element("Rahul"), element("Hello Rahul"))
        )
        val older = ScreenSnapshot(
            packageName = "com.whatsapp", activityName = "ConversationActivity",
            capturedAt = before.capturedAt - 1, elements = listOf(element("Rahul"), element("Hello Rahul"))
        )
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(before, stale, "Hello Rahul", "Rahul"))
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(before, older, "Hello Rahul", "Rahul"))
    }

    @Test fun rejectsPreexistingMessageAndDuplicateVisibleRecipient() {
        val beforeWithOldCopy = screen("com.whatsapp", element("Rahul"), element("Hello Rahul"))
        val afterWithNewCopy = screen("com.whatsapp", element("Rahul"), element("Hello Rahul"), element("Hello Rahul"))
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            beforeWithOldCopy, afterWithNewCopy, "Hello Rahul", "Rahul"
        ))
        val before = screen("com.whatsapp", element("Rahul"))
        val ambiguousRecipient = screen("com.whatsapp", element("Rahul"), element("Rahul"), element("Hello Rahul", description = "You • Sent"))
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            before, ambiguousRecipient, "Hello Rahul", "Rahul"
        ))
    }

    @Test fun messageBodyCannotForgeOutgoingDeliveryMarker() {
        val before = screen("com.whatsapp", element("Rahul"))
        val forgedBody = screen(
            "com.whatsapp",
            element("Rahul"),
            element("I sent it: Hello Rahul")
        )
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            before, forgedBody, "Hello Rahul", "Rahul"
        ))

        val forgedDescription = screen(
            "com.whatsapp", element("Rahul"),
            element("Hello Rahul", description = "I sent it: Hello Rahul")
        )
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            before, forgedDescription, "Hello Rahul", "Rahul"
        ))
    }
}
