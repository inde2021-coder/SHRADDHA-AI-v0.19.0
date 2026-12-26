package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class WindowsCompanionCommandAdapterTest {
    @Test fun advertisesOnlyActionsWithIndependentWindowsPostconditions() {
        val received = mutableListOf<OperatorStep>()
        val adapter = WindowsCompanionCommandAdapter { step ->
            received += step
            true
        }
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, adapter.platform)
        assertEquals(setOf(
            OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT,
            OperatorActionType.TYPE_TEXT, OperatorActionType.SCROLL_FORWARD,
            OperatorActionType.SCROLL_BACKWARD, OperatorActionType.BACK,
            OperatorActionType.HOME
        ), adapter.supportedActions)

        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Search",
            expectedVisibleText = "Search results"), true))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.TYPE_TEXT, target = "Search",
            value = "weather"), true))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.SCROLL_FORWARD,
            expectedVisibleText = "Next results"), true))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.SCROLL_BACKWARD,
            expectedVisibleText = "Previous results"), true))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.BACK,
            expectedVisibleText = "Previous page"), true))
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.HOME,
            expectedVisibleText = "Recycle Bin"), true))

        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))
        listOf(
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT,
            OperatorActionType.LONG_CLICK, OperatorActionType.SELECT_FILE
        ).forEach { unsupported ->
            assertFalse("Must not dispatch $unsupported without a verified Windows adapter",
                adapter.execute(OperatorStep(unsupported, target = "Search",
                    expectedVisibleText = "Expected state"), true))
        }
        assertEquals(7, received.size)
    }

    @Test fun mapsPlannerStepsToExactAllowlistedWindowsPayloads() {
        assertEquals(mapOf("kind" to "open_app", "appName" to "Notepad"),
            windowsActionPayload(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad")))
        assertEquals(mapOf(
            "kind" to "click_text", "text" to "Continue",
            "expectedVisibleText" to "Welcome",
            "requiredContextText" to "", "expectedMessageText" to "",
            "explicitlyAuthorizedByUser" to false
        ), windowsActionPayload(OperatorStep(OperatorActionType.CLICK_TEXT,
            target = "Continue", expectedVisibleText = "Welcome")))
        assertEquals(mapOf("kind" to "type", "target" to "Search", "text" to "weather"),
            windowsActionPayload(OperatorStep(OperatorActionType.TYPE_TEXT,
                target = "Search", value = "weather")))
        assertEquals(mapOf("kind" to "scroll", "amount" to -3,
            "expectedVisibleText" to "Next results"),
            windowsActionPayload(OperatorStep(OperatorActionType.SCROLL_FORWARD,
                expectedVisibleText = "Next results")))
        assertEquals(mapOf("kind" to "scroll", "amount" to 3,
            "expectedVisibleText" to "Previous results"),
            windowsActionPayload(OperatorStep(OperatorActionType.SCROLL_BACKWARD,
                expectedVisibleText = "Previous results")))
        assertEquals(mapOf("kind" to "back", "expectedVisibleText" to "Previous page"),
            windowsActionPayload(OperatorStep(OperatorActionType.BACK,
                expectedVisibleText = "Previous page")))
        assertEquals(mapOf("kind" to "home", "expectedVisibleText" to "Recycle Bin"),
            windowsActionPayload(OperatorStep(OperatorActionType.HOME,
                expectedVisibleText = "Recycle Bin")))

        val safeSteps = listOf(
            OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"),
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Continue",
                expectedVisibleText = "Welcome"),
            OperatorStep(OperatorActionType.TYPE_TEXT, target = "Search", value = "weather"),
            OperatorStep(OperatorActionType.SCROLL_FORWARD, expectedVisibleText = "Next results"),
            OperatorStep(OperatorActionType.SCROLL_BACKWARD, expectedVisibleText = "Previous results"),
            OperatorStep(OperatorActionType.BACK, expectedVisibleText = "Previous page"),
            OperatorStep(OperatorActionType.HOME, expectedVisibleText = "Recycle Bin"),
            OperatorStep(OperatorActionType.CLICK_TEXT, target = "Send",
                expectedVisibleText = "Namaste", requiredContextText = "Rahul",
                expectedMessageText = "Namaste", explicitlyAuthorizedByUser = true)
        )
        safeSteps.forEach { step ->
            val payload = windowsActionPayload(step)
            assertNotNull("Expected a Windows payload for ${step.action}", payload)
            assertTrue("Payload must satisfy the strict Windows request policy for ${step.action}",
                `in`.shraddha.ai.link.RemoteActionRequestPolicy.isValidWindowsAction(payload!!))
        }

        assertNull(windowsActionPayload(OperatorStep(OperatorActionType.BACK)))
        assertNull(windowsActionPayload(OperatorStep(OperatorActionType.CLICK_TEXT, target = "Continue")))
    }

    @Test fun forwardsWhetherTheUniversalPlannerRequiredConfirmation() {
        var confirmationRequired: Boolean? = null
        val adapter = WindowsCompanionCommandAdapter({ _, confirmed ->
            confirmationRequired = confirmed
            true
        }, null)
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals(false, confirmationRequired)
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), true))
        assertEquals(true, confirmationRequired)
    }

    @Test fun windowsAdapterRejectsLikeWithoutPcPostContextVerification() {
        var calls = 0
        val adapter = WindowsCompanionCommandAdapter({ _, _ -> calls++; true }, null)
        assertFalse(adapter.execute(OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Liked",
            requiredContextText = "first Reel by Rahul",
            explicitlyAuthorizedByUser = true
        ), true))
        assertEquals(0, calls)
    }

    @Test fun propagatesCancellationSignalToTheInFlightWindowsTransport() {
        var cancellationObserved = false
        val adapter = WindowsCompanionCommandAdapter(
            executeVerified = { _, _ -> fail("cancellable transport should be used"); false },
            executeVerifiedCancellable = { _, _, isCancelled ->
                cancellationObserved = isCancelled()
                true
            }
        )
        assertTrue(adapter.execute(
            OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"), false
        ) { true })
        assertTrue(cancellationObserved)
    }

    @Test fun windowsAdapterNeverUpgradesAnUnverifiedRemoteResult() {
        val adapter = WindowsCompanionCommandAdapter { false }
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"), false))
    }
}

