package `in`.shraddha.ai.operator

import android.graphics.Rect
import java.util.UUID

data class ScreenElement(
    val id: String,
    val text: String,
    val description: String,
    val className: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val password: Boolean,
    val packageName: String = "",
    val hintText: String = "",
    // Primitive coordinates keep geometry policies testable on the local JVM where
    // android.graphics.Rect is a stub; production defaults snapshot the real bounds.
    val screenLeft: Int = bounds.left,
    val screenTop: Int = bounds.top,
    val screenRight: Int = bounds.right,
    val screenBottom: Int = bounds.bottom,
    val longClickable: Boolean = false
)

data class ScreenSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val packageName: String,
    val activityName: String,
    val capturedAt: Long,
    val elements: List<ScreenElement>
)

enum class OperatorActionType { OPEN_APP, CLICK_TEXT, LONG_CLICK, TYPE_TEXT, SELECT_FILE, BACK, HOME, SCROLL_FORWARD, SCROLL_BACKWARD, SWIPE_UP, SWIPE_DOWN, SWIPE_LEFT, SWIPE_RIGHT }

data class OperatorStep(
    val action: OperatorActionType,
    val target: String = "",
    val value: String = "",
    val expectedVisibleText: String = "",
    val requiresConfirmation: Boolean = false,
    val explicitlyAuthorizedByUser: Boolean = false,
    /** Exact recipient label that must be uniquely visible in the live conversation before Send. */
    val requiredContextText: String = "",
    /** Exact text entered in the immediately preceding step for independent send verification. */
    val expectedMessageText: String = "",
    /** Explicit platform chosen from the user's literal command; Android is the safe default. */
    val preferredPlatform: UniversalCommandPlatform? = null
)

enum class OperatorTaskState { IDLE, OBSERVING, EXECUTING, VERIFYING, WAITING_CONFIRMATION, WAITING_AUTHENTICATION, COMPLETED, FAILED, CANCELLED }

data class OperatorEvent(val state: OperatorTaskState, val message: String, val snapshot: ScreenSnapshot? = null, val stepIndex: Int? = null)
