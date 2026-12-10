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
        assertEquals(setOf(
            OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.TYPE_TEXT,
            OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD
        ), adapter.supportedActions)
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals(1, calls)
        assertEquals("Notepad", received)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))
        // UIA click, exact focused-field text entry, and bounded scroll with a
        // fresh visible-text postcondition are verified by the companion.
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Search", expectedVisibleText = "Search results"), false
        ))
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.TYPE_TEXT, target = "Search", value = "weather"), false
        ))
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.SCROLL_FORWARD, expectedVisibleText = "Next results"), false
        ))
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.SCROLL_BACKWARD, expectedVisibleText = "Previous results"), false
        ))
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.SCROLL_FORWARD), false))
        listOf(
            OperatorStep(OperatorActionType.BACK),
            OperatorStep(OperatorActionType.HOME),
            OperatorStep(OperatorActionType.SCROLL_FORWARD),
            OperatorStep(OperatorActionType.SCROLL_BACKWARD),
            OperatorStep(OperatorActionType.SWIPE_UP),
            OperatorStep(OperatorActionType.LONG_CLICK, target = "More")
        ).forEach { unsupported ->
            assertFalse("Must not dispatch ${unsupported.action}", adapter.execute(unsupported, true))
        }
        assertEquals(5, calls)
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
