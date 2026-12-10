package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class WindowsCompanionCommandAdapterTest {
    @Test fun onlyVerifiedAllowlistedWindowsAppLaunchesAreAdvertisedAndDispatched() {
        var calls = 0
        var received = ""
        val adapter = WindowsCompanionCommandAdapter { step ->
            calls++
            received = step.target
            true
        }
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, adapter.platform)
        assertEquals(setOf(OperatorActionType.OPEN_APP), adapter.supportedActions)
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals(1, calls)
        assertEquals("Notepad", received)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))
        // Until Windows exposes a fresh UIA/OCR snapshot and matching postcondition
        // verifier, every non-launch operation must remain unsupported on this route.
        listOf(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"),
            OperatorStep(OperatorActionType.TYPE_TEXT, target = "Message", value = "Hello"),
            OperatorStep(OperatorActionType.BACK),
            OperatorStep(OperatorActionType.HOME),
            OperatorStep(OperatorActionType.SCROLL_FORWARD),
            OperatorStep(OperatorActionType.SCROLL_BACKWARD),
            OperatorStep(OperatorActionType.SWIPE_UP),
            OperatorStep(OperatorActionType.LONG_CLICK, target = "More")
        ).forEach { unsupported ->
            assertFalse("Must not dispatch ${unsupported.action}", adapter.execute(unsupported, true))
        }
        assertEquals(1, calls)
    }

    @Test fun forwardsWhetherTheUniversalPlannerRequiredConfirmation() {
        var confirmationRequired: Boolean? = null
        val adapter = WindowsCompanionCommandAdapter { _, confirmed ->
            confirmationRequired = confirmed
            true
        }
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals(false, confirmationRequired)
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), true))
        assertEquals(true, confirmationRequired)
    }

    @Test fun windowsAdapterNeverUpgradesAnUnverifiedRemoteResult() {
        val adapter = WindowsCompanionCommandAdapter { false }
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"), false))
    }
}
