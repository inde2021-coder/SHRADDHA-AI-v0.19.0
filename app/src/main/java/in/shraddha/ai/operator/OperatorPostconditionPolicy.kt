package `in`.shraddha.ai.operator

import android.graphics.Rect
import java.util.Locale

/**
 * Verifies the result of a visible action against fresh accessibility evidence.
 * Public/social actions are not considered successful merely because some unrelated
 * text appeared elsewhere on the screen.
 */
object OperatorPostconditionPolicy {
    /**
     * A Send action may proceed only when the exact recipient label is uniquely visible
     * as non-editable content in the current live screen. Repeated names are ambiguous.
     */
    fun hasUniqueVisibleContext(snapshot: ScreenSnapshot, expected: String): Boolean {
        val wanted = normalize(expected)
        if (wanted.isBlank()) return false
        val matches = snapshot.elements.filter { element ->
            !element.password && !element.editable &&
                listOf(element.text, element.description).any { normalize(it) == wanted }
        }
        return matches.size == 1
    }
    fun verify(step: OperatorStep, before: ScreenSnapshot, after: ScreenSnapshot): Boolean {
        val expected = step.expectedVisibleText.trim()
        if (expected.isBlank()) return false

        val visible = after.elements.filter { !it.password }
        if (step.action == OperatorActionType.SELECT_FILE) {
            // A picker result is proven only when control returns to the calling app
            // and the exact requested filename is now attached to a visible field/label.
            val exactAttachment = visible.any { element ->
                listOf(element.text, element.description, element.hintText)
                    .any { it.trim().equals(expected, ignoreCase = true) }
            }
            return before.packageName != after.packageName && exactAttachment
        }
        if (step.explicitlyAuthorizedByUser && isSendTarget(step.target)) {
            // Only a Send control uses message-delivery verification. Other authorized
            // actions (Like/Follow/Share/Comment) must reach their own action-specific
            // postconditions below; authorization is not a postcondition type.
            val priorMatches = before.elements.count { element ->
                !element.password && !element.editable && containsExpected(element, expected)
            }
            val deliveredMatches = visible.count { element ->
                !element.editable && containsExpected(element, expected)
            }
            val composerStillContains = visible.any { element ->
                element.editable && containsExpected(element, expected)
            }
            // Accessibility evidence is accepted only when it is a single newly visible
            // conversation item in the same target app. Repeated copies, stale content,
            // a changed package, or a composer-only value are ambiguous/uncertain.
            return before.packageName == after.packageName &&
                priorMatches == 0 && deliveredMatches == 1 && !composerStillContains
        }

        // A postcondition must be newly visible after this step, not merely somewhere
        // on the screen before and after it.
        if (before.elements.any { !it.password && containsExpected(it, expected) }) return false

        val target = normalize(step.target)
        return when {
            isLikeTarget(target) -> {
                isExpectedLikeState(expected) &&
                    stateAppearsInOriginalControl(before, after, step.target, expected)
            }
            isFollowTarget(target) -> {
                isExpectedFollowState(expected) &&
                    stateAppearsInOriginalControl(before, after, step.target, expected)
            }
            isShareTarget(target) -> {
                isExpectedShareState(expected) &&
                    visible.any { !it.editable && containsExpected(it, expected) }
            }
            isCommentTarget(target) ->
                visible.any { !it.editable && containsExpected(it, expected) }
            else -> visible.any { containsExpected(it, expected) }
        }
    }

    private fun containsExpected(element: ScreenElement, expected: String): Boolean =
        element.text.contains(expected, ignoreCase = true) ||
            element.description.contains(expected, ignoreCase = true) ||
            element.hintText.contains(expected, ignoreCase = true)

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private fun isSendTarget(target: String): Boolean {
        val normalized = normalize(target)
        return normalized.contains("send") || normalized.contains("भेज") || normalized.contains("सेंड")
    }

    private fun isLikeTarget(target: String) =
        target in setOf("like", "like button", "लाइक", "पसंद")

    private fun isFollowTarget(target: String) =
        target in setOf("follow", "follow button", "फॉलो", "अनुसरण")

    private fun isShareTarget(target: String) =
        target in setOf("share", "share button", "शेयर", "साझा करें")

    private fun isCommentTarget(target: String) =
        target in setOf("comment", "comment button", "कमेंट", "टिप्पणी")

    private fun isExpectedLikeState(value: String): Boolean {
        val state = normalize(value)
        return state in setOf("unlike", "liked", "पसंद किया", "पसंद किया गया")
    }

    private fun isExpectedFollowState(value: String): Boolean {
        val state = normalize(value)
        return state in setOf("following", "requested", "फॉलो कर रहे हैं", "अनुसरण कर रहे हैं")
    }

    private fun isExpectedShareState(value: String): Boolean {
        val state = normalize(value)
        return state in setOf("shared", "link copied", "साझा किया", "लिंक कॉपी हुआ")
    }

    private fun stateAppearsInOriginalControl(
        before: ScreenSnapshot,
        after: ScreenSnapshot,
        target: String,
        expected: String
    ): Boolean {
        val oldControls = before.elements.filter { element ->
            element.clickable && !element.password &&
                listOf(element.text, element.description).any {
                    it.isNotBlank() && it.trim().equals(target.trim(), ignoreCase = true)
                }
        }
        if (oldControls.size != 1) return false
        val oldBounds = oldControls.single().bounds
        val expanded = Rect(oldBounds).apply { inset(-48, -48) }
        return after.elements.any { element ->
            !element.password && !element.editable &&
                containsExpected(element, expected) &&
                (Rect.intersects(expanded, element.bounds) ||
                    expanded.contains(element.bounds.centerX(), element.bounds.centerY()))
        }
    }
}
