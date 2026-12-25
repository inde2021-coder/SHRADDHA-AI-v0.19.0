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
            // Provider-specific rules deliberately reject generic toasts and relay ACKs.
            // Recipient identity must be explicit and visible in both fresh snapshots.
            return ExternalActionEvidencePolicy.verifyMessageDelivery(
                before = before,
                after = after,
                expectedMessage = expected,
                expectedRecipient = step.requiredContextText
            )
        }

        // A postcondition must be newly visible after this step, not merely somewhere
        // on the screen before and after it.
        if (before.elements.any { !it.password && containsExpected(it, expected) }) return false

        val target = normalize(step.target)
        if ((isSocialTarget(target) || (isPostTarget(target) && step.expectedMessageText.isNotBlank())) &&
            (!hasUniqueVisibleContext(before, step.requiredContextText) ||
                !hasUniqueVisibleContext(after, step.requiredContextText))) return false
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
            isPostTarget(target) && step.expectedMessageText.isNotBlank() -> {
                val exactComment = step.expectedMessageText
                !before.elements.any { !it.password && !it.editable && containsExpected(it, exactComment) } &&
                    visible.any { !it.editable && containsExpected(it, exactComment) }
            }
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

    private fun isSocialTarget(target: String): Boolean =
        isLikeTarget(target) || isFollowTarget(target) || isShareTarget(target) || isCommentTarget(target)

    private fun isPostTarget(target: String): Boolean =
        containsTargetToken(target, setOf("post", "publish", "पोस्ट", "प्रकाशित"))

    private fun containsTargetToken(target: String, tokens: Set<String>): Boolean =
        tokens.any { token ->
            Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(token) + "([^\\p{L}\\p{N}]|$)")
                .containsMatchIn(target)
        }

    private fun isLikeTarget(target: String) =
        containsTargetToken(target, setOf("like", "liked", "liking", "लाइक", "पसंद"))

    private fun isFollowTarget(target: String) =
        containsTargetToken(target, setOf("follow", "following", "unfollow", "फॉलो", "अनुसरण"))

    private fun isShareTarget(target: String) =
        containsTargetToken(target, setOf("share", "shared", "sharing", "शेयर", "साझा"))

    private fun isCommentTarget(target: String) =
        containsTargetToken(target, setOf("comment", "comments", "reply", "कमेंट", "टिप्पणी", "जवाब"))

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
        val oldControl = oldControls.single()
        val left = oldControl.screenLeft - 48
        val top = oldControl.screenTop - 48
        val right = oldControl.screenRight + 48
        val bottom = oldControl.screenBottom + 48
        return after.elements.any { element ->
            val overlapsOriginalControlRegion =
                element.screenLeft <= right && element.screenRight >= left &&
                    element.screenTop <= bottom && element.screenBottom >= top
            !element.password && !element.editable &&
                containsExpected(element, expected) && overlapsOriginalControlRegion
        }
    }
}
