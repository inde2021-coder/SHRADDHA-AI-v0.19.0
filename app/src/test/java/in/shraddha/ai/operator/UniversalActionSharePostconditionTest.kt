package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class UniversalActionSharePostconditionTest {
    private var sequence = 0L
    private fun item(text: String, clickable: Boolean = false, editable: Boolean = false) = ScreenElement(
        id = text, text = text, description = "", className = "Button",
        bounds = Rect(10, 100, 110, 150), clickable = clickable, editable = editable,
        scrollable = false, password = false
    )
    private fun screen(vararg elements: ScreenElement) = ScreenSnapshot(
        packageName = "com.instagram.android", activityName = "PostActivity",
        capturedAt = ++sequence, elements = elements.toList()
    )

    @Test fun shareRequiresNewVisibleNonEditablePostcondition() {
        val before = screen(item("Share", clickable = true))
        val step = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Share", expectedVisibleText = "Shared")
        assertFalse(OperatorPostconditionPolicy.verify(step, before, screen(item("Bluetooth"))))
        assertTrue(OperatorPostconditionPolicy.verify(step, before, screen(item("Shared"))))
        assertFalse(OperatorPostconditionPolicy.verify(step, before, screen(item("Shared", editable = true))))
    }

    @Test fun preexistingShareConfirmationCannotVerifyNewShare() {
        val before = screen(item("Share", clickable = true), item("Shared"))
        val after = screen(item("Shared"))
        val step = OperatorStep(OperatorActionType.CLICK_TEXT, target = "Share", expectedVisibleText = "Shared")
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }
}
