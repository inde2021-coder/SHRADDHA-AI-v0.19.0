package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class ExternalActionEvidencePolicyTest {
    private fun element(text: String, editable: Boolean = false) = ScreenElement(
        id = text.lowercase().replace(" ", "_"), text = text, description = "",
        className = if (editable) "EditText" else "TextView",
        bounds = Rect(0, 0, 300, 50), clickable = false, editable = editable,
        scrollable = false, password = false
    )

    private fun screen(pkg: String, vararg elements: ScreenElement) = ScreenSnapshot(
        packageName = pkg, activityName = "ConversationActivity",
        capturedAt = 10L, elements = elements.toList()
    )

    private fun verify(pkg: String, before: ScreenSnapshot, after: ScreenSnapshot) =
        ExternalActionEvidencePolicy.verifyMessageDelivery(before, after, "Hello Rahul", "Rahul")

    @Test fun whatsappRequiresNewConversationItemRecipientAndClearedComposer() {
        val before = screen("com.whatsapp", element("Rahul"), element("Send"))
        val after = screen("com.whatsapp", element("Rahul"), element("Hello Rahul"))
        assertTrue(verify("com.whatsapp", before, after))
        assertFalse(verify("com.whatsapp", before,
            screen("com.whatsapp", element("Rahul"), element("Hello Rahul", editable = true))))
    }

    @Test fun instagramDirectMessageRequiresNewMessageInSameConversation() {
        val before = screen("com.instagram.android", element("Rahul"))
        val after = screen("com.instagram.android", element("Rahul"), element("Hello Rahul"))
        assertTrue(verify("com.instagram.android", before, after))
        assertFalse(verify("com.instagram.android", before,
            screen("com.instagram.android", element("Rahul"), element("Hello Rahul"), element("Hello Rahul"))))
    }

    @Test fun emailRequiresSentFolderAndMessageAndRecipientEvidence() {
        val before = screen("com.google.android.gm", element("Rahul"))
        val sent = screen("com.google.android.gm", element("Rahul"), element("Hello Rahul"), element("Sent"))
        assertTrue(verify("com.google.android.gm", before, sent))
        val toastOnly = screen("com.google.android.gm", element("Rahul"), element("Hello Rahul"), element("Message sent"))
        assertFalse(verify("com.google.android.gm", before, toastOnly))
    }

    @Test fun rejectsUnknownProviderCrossAppEvidenceAndMissingRecipient() {
        val before = screen("com.example.mail", element("Rahul"))
        val after = screen("com.example.mail", element("Rahul"), element("Hello Rahul"))
        assertFalse(verify("com.example.mail", before, after))
        val whatsappBefore = screen("com.whatsapp", element("Rahul"))
        val otherAppAfter = screen("com.android.systemui", element("Rahul"), element("Hello Rahul"))
        assertFalse(verify("com.whatsapp", whatsappBefore, otherAppAfter))
        assertFalse(ExternalActionEvidencePolicy.verifyMessageDelivery(
            whatsappBefore, after, "Hello Rahul", ""
        ))
    }
}
