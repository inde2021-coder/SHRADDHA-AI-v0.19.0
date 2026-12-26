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
        assertEquals(setOf(OperatorActionType.OPEN_APP), adapter.supportedActions)

        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals("Notepad", received.last().target)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))

        listOf(
            OperatorActionType.CLICK_TEXT, OperatorActionType.TYPE_TEXT,
            OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
            OperatorActionType.BACK, OperatorActionType.HOME,
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT,
            OperatorActionType.LONG_CLICK
        ).forEach { unsupported ->
            assertFalse("Must not advertise or dispatch $unsupported without its own PC postcondition verifier",
                adapter.execute(OperatorStep(unsupported, target = "Search", value = "weather",
                    expectedVisibleText = "Expected state"), true))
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
