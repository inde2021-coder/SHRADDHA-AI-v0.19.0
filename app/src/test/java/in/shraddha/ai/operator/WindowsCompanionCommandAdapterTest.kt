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
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send"), true))
        assertEquals(1, calls)
    }

    @Test fun windowsAdapterNeverUpgradesAnUnverifiedRemoteResult() {
        val adapter = WindowsCompanionCommandAdapter { false }
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"), false))
    }
}
