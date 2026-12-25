package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class WindowsCompanionCommandAdapterTest {
    @Test fun advertisesOnlyActionsWithIndependentWindowsPostconditions() {
        var calls = 0
        val received = mutableListOf<OperatorStep>()
        val adapter = WindowsCompanionCommandAdapter { step, _ ->
            calls++
            received += step
            true
        }
        assertEquals(UniversalCommandPlatform.WINDOWS_COMPANION, adapter.platform)
        assertEquals(
            setOf(
                OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT,
                OperatorActionType.TYPE_TEXT, OperatorActionType.BACK,
                OperatorActionType.HOME, OperatorActionType.SCROLL_FORWARD,
                OperatorActionType.SCROLL_BACKWARD
            ),
            adapter.supportedActions
        )

        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Like",
            expectedVisibleText = "Unlike", requiredContextText = "Reel by Alice"
        ), true))
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.TYPE_TEXT, target = "Search", value = "weather"
        ), false))
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.SCROLL_FORWARD, expectedVisibleText = "Older results"
        ), false))
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.BACK, expectedVisibleText = "Previous page"
        ), false))
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.HOME, expectedVisibleText = "Desktop"
        ), false))

        assertEquals(6, calls)
        assertEquals(6, received.size)
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Unknown App"), false))
        listOf(
            OperatorActionType.LONG_CLICK, OperatorActionType.SELECT_FILE,
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT
        ).forEach { unsupported ->
            assertFalse(adapter.execute(OperatorStep(
                unsupported, target = "Search", value = "weather",
                expectedVisibleText = "Expected state"
            ), true))
        }
        assertEquals(6, calls)
    }

    @Test fun buildsActionBoundPayloadsForClickTypeScrollBackAndHome() {
        val click = WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Send",
            expectedVisibleText = "Hello Rahul",
            requiredContextText = "Rahul",
            expectedMessageText = "Hello Rahul",
            explicitlyAuthorizedByUser = true
        ))!!
        assertEquals("click_text", click.optString("kind"))
        assertEquals("Send", click.optString("text"))
        assertEquals("Hello Rahul", click.optString("expectedVisibleText"))
        assertEquals("Rahul", click.optString("requiredContextText"))
        assertEquals("Hello Rahul", click.optString("expectedMessageText"))
        assertTrue(click.optBoolean("explicitlyAuthorizedByUser"))

        val post = WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Post",
            expectedVisibleText = "Comment posted",
            requiredContextText = "Target post: sunset",
            expectedMessageText = "Great work",
            explicitlyAuthorizedByUser = true
        ))!!
        assertEquals("Comment posted", post.optString("expectedVisibleText"))
        assertEquals("Great work", post.optString("expectedMessageText"))
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Post",
            expectedVisibleText = "Comment posted",
            expectedMessageText = "Great work",
            explicitlyAuthorizedByUser = true
        )))

        val type = WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.TYPE_TEXT, target = "Search", value = "weather"
        ))!!
        assertEquals("type", type.optString("kind"))
        assertEquals("Search", type.optString("target"))
        assertEquals("weather", type.optString("text"))

        val down = WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.SCROLL_FORWARD, expectedVisibleText = "Older results"
        ))!!
        assertEquals(-3, down.optInt("amount"))
        val up = WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.SCROLL_BACKWARD, expectedVisibleText = "Newer results"
        ))!!
        assertEquals(3, up.optInt("amount"))

        assertEquals("back", WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.BACK, expectedVisibleText = "Previous page"
        ))!!.optString("kind"))
        assertEquals("home", WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.HOME, expectedVisibleText = "Desktop"
        ))!!.optString("kind"))
    }

    @Test fun rejectsMissingPostconditionsAndAmbiguousExternalMutationTargets() {
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Like", expectedVisibleText = "Unlike"
        )))
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Save"
        )))
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.TYPE_TEXT, target = "Search", value = ""
        )))
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.SCROLL_FORWARD
        )))
        assertNull(WindowsCompanionActionPayload.fromStep(OperatorStep(
            OperatorActionType.BACK
        )))
    }

    @Test fun explicitOneToOneSendAvoidsDuplicatePcConfirmationButGroupOrAmbiguousSendDoesNot() {
        val exactSend = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send",
            expectedVisibleText = "I am on my way",
            requiredContextText = "Rahul Sharma",
            expectedMessageText = "I am on my way",
            explicitlyAuthorizedByUser = true
        )
        assertFalse(WindowsCompanionActionPayload.requiresPcConfirmation(exactSend))
        assertTrue(WindowsCompanionActionPayload.requiresPcConfirmation(exactSend.copy(
            explicitlyAuthorizedByUser = false
        )))
        assertTrue(WindowsCompanionActionPayload.requiresPcConfirmation(exactSend.copy(
            requiredContextText = "Rahul and family group"
        )))
        assertTrue(WindowsCompanionActionPayload.requiresPcConfirmation(exactSend.copy(
            expectedVisibleText = "Message sent"
        )))
        assertTrue(WindowsCompanionActionPayload.requiresPcConfirmation(exactSend.copy(
            target = "Post"
        )))
    }

    @Test fun forwardsWhetherTheUniversalPlannerRequiredConfirmation() {
        var confirmationRequired: Boolean? = null
        val adapter = WindowsCompanionCommandAdapter { _, confirmed ->
            confirmationRequired = confirmed
            true
        }
        assertTrue(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Notepad"), false))
        assertEquals(false, confirmationRequired)
        assertTrue(adapter.execute(OperatorStep(
            OperatorActionType.CLICK_TEXT, target = "Open", expectedVisibleText = "Opened"
        ), true))
        assertEquals(true, confirmationRequired)
    }

    @Test fun windowsAdapterNeverUpgradesAnUnverifiedRemoteResult() {
        val adapter = WindowsCompanionCommandAdapter { false }
        assertFalse(adapter.execute(OperatorStep(OperatorActionType.OPEN_APP, target = "Chrome"), false))
    }
}
