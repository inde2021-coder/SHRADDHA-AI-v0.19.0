package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExplicitServiceWorkflowPolicyTest {
    private val allowed = setOf("com.whatsapp", "com.whatsapp.w4b")

    @Test fun requiresRequestedAppToBeOpenedFirstWhenForegroundDiffers() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "OPEN_APP", "WhatsApp", listOf("WhatsApp")
        )
        assertNull(error)
    }

    @Test fun rejectsServiceActionsWithoutOpeningRequestedApp() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "CLICK_TEXT", "Chats", emptyList()
        )
        assertEquals(true, error?.contains("पहले सही app खोलें"))
    }

    @Test fun rejectsMidWorkflowSwitchToAnotherApp() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.whatsapp", allowed, "WhatsApp", "CLICK_TEXT", "Chats", listOf("Instagram")
        )
        assertEquals(true, error?.contains("दूसरे app पर switch"))
    }

    @Test fun rejectsMultipleAppLaunchesEvenWhenTheyNameSameService() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "OPEN_APP", "WhatsApp",
            listOf("WhatsApp", "WhatsApp")
        )
        assertEquals(true, error?.contains("दूसरे app पर switch"))
    }

    @Test fun allowsWorkflowAlreadyInsideRequestedAppWithoutAppLaunch() {
        assertNull(ExplicitServiceWorkflowPolicy.validate(
            "com.whatsapp", allowed, "WhatsApp", "CLICK_TEXT", "Chats", emptyList()
        ))
    }

    @Test fun rejectsUnrelatedLaunchWhenAlreadyInsideRequestedApp() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.whatsapp", allowed, "WhatsApp", "OPEN_APP", "Instagram", listOf("Instagram")
        )
        assertEquals(true, error?.contains("दूसरे app पर switch"))
    }

    @Test fun allowsExplicitBoundedCrossAppTransitionNamedByUser() {
        assertNull(ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "OPEN_APP", "WhatsApp",
            listOf("WhatsApp", "Instagram"),
            "Open WhatsApp, then switch to Instagram"
        ))
    }

    @Test fun rejectsCrossAppTransitionWithoutExplicitTransitionPhrase() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "OPEN_APP", "WhatsApp",
            listOf("WhatsApp", "Instagram"), "Open WhatsApp and Instagram"
        )
        assertEquals(true, error?.contains("स्पष्ट transition command"))
    }

    @Test fun rejectsTooManyAppTransitions() {
        val error = ExplicitServiceWorkflowPolicy.validate(
            "com.android.launcher", allowed, "WhatsApp", "OPEN_APP", "WhatsApp",
            listOf("WhatsApp", "Instagram", "Gmail", "Facebook"),
            "Open WhatsApp then switch to Instagram then open Gmail then open Facebook"
        )
        assertEquals(true, error?.contains("अधिकतम तीन"))
    }

}
