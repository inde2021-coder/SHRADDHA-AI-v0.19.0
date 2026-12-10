package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class WindowsCompanionCommandAdapterTest {
    @Test fun advertisesAndDispatchesOnlyActionsWithIndependentWindowsPostconditions() {
        var calls = 0
        val received = mutableListOf<OperatorStep>()
        val adapter = WindowsCompanionCommandAdapter { step ->
            calls++
            received += step
            true
        }
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, adapter.platform)
        assertEquals(setOf(
            OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.TYPE_TEXT,
            OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
            OperatorActionType.BACK, OperatorActionType.HOME,
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT
        ), adapter.supportedActions)

        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals("Notepad", received.last().target)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Search", expectedVisibleText = "Search results"), false))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.TYPE_TEXT, target = "Search", value = "weather"), false))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.SCROLL_FORWARD, expectedVisibleText = "Next results"), false))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.SCROLL_BACKWARD, expectedVisibleText = "Previous results"), false))

        listOf(
            OperatorActionType.BACK to "Previous page",
            OperatorActionType.HOME to "Recycle Bin",
            OperatorActionType.SWIPE_UP to "Top section",
            OperatorActionType.SWIPE_DOWN to "Bottom section",
            OperatorActionType.SWIPE_LEFT to "Next page",
            OperatorActionType.SWIPE_RIGHT to "Previous page"
        ).forEach { (action, postcondition) ->
            assertTrue("$action should dispatch with a fresh PC postcondition",
                adapter.execute(OperatorStep(action, expectedVisibleText = postcondition), false))
        }

        listOf(
            OperatorStep(OperatorActionType.SCROLL_FORWARD),
            OperatorStep(OperatorActionType.BACK),
            OperatorStep(OperatorActionType.HOME),
            OperatorStep(OperatorActionType.SWIPE_LEFT),
            OperatorStep(OperatorActionType.LONG_CLICK, target = "More")
        ).forEach { unsupported ->
            assertFalse("Must not dispatch " + unsupported.action + " without required proof",
                adapter.execute(unsupported, true))
        }
        assertEquals(11, calls)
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
