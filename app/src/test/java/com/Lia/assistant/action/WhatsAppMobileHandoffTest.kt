package com.Lia.assistant.action

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppMobileHandoffTest {
    @Test fun acceptsOnlyExactComposeDeepLink() {
        assertTrue(WhatsAppMobileHandoff.isComposeDeepLink("shraddha://whatsapp/compose"))
    }

    @Test fun rejectsLookalikeOrParameterizedLinks() {
        listOf(
            "https://whatsapp/compose",
            "shraddha://whatsapp/send",
            "shraddha://other/compose",
            "shraddha://whatsapp/compose?to=+919876543210",
            "shraddha://whatsapp/compose#send",
            "shraddha://user@whatsapp/compose",
            "shraddha://whatsapp:443/compose",
            "shraddha://whatsapp/compose/extra",
            "",
            null
        ).forEach { assertFalse("must reject $it", WhatsAppMobileHandoff.isComposeDeepLink(it)) }
    }

    @Test fun rejectsOversizedInput() {
        assertFalse(WhatsAppMobileHandoff.isComposeDeepLink("shraddha://whatsapp/compose" + "x".repeat(300)))
    }
}
