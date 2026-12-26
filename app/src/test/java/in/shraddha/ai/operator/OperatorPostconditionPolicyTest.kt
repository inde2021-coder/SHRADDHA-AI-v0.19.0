package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.*
import org.junit.Test

class OperatorPostconditionPolicyTest {
    private var captureSequence = 0L
    private fun element(
        text: String,
        bounds: Rect,
        clickable: Boolean = false,
        editable: Boolean = false,
        description: String = "",
        left: Int = 0,
        top: Int = 0,
        right: Int = 0,
        bottom: Int = 0
    ) = ScreenElement(
        id = text.lowercase().replace(" ", "_"),
        text = text,
        description = description,
        className = "Button",
        bounds = bounds,
        screenLeft = left,
        screenTop = top,
        screenRight = right,
        screenBottom = bottom,
        clickable = clickable,
        editable = editable,
        scrollable = false,
        password = false
    )

    private fun snapshot(vararg elements: ScreenElement) = ScreenSnapshot(
        packageName = "com.whatsapp",
        activityName = "FeedActivity",
        capturedAt = ++captureSequence,
        elements = elements.toList()
    )

    @Test fun likeMustChangeToLikedStateInTheSameVisibleControlRegion() {
        val before = snapshot(element("Like", Rect(10, 100, 110, 150), clickable = true, left = 10, top = 100, right = 110, bottom = 150), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val after = snapshot(element("Unlike", Rect(10, 100, 110, 150), clickable = true, left = 10, top = 100, right = 110, bottom = 150), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Unlike",
            requiredContextText = "Target post: sunset"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun descriptiveLikeControlStillRequiresSameControlStateTransition() {
        val before = snapshot(
            element("Like this post", Rect(10, 100, 150, 150), clickable = true,
                left = 10, top = 100, right = 150, bottom = 150),
            element("Target post: sunset", Rect(0, 10, 300, 60))
        )
        val after = snapshot(
            element("Unlike", Rect(10, 100, 150, 150), clickable = true,
                left = 10, top = 100, right = 150, bottom = 150),
            element("Target post: sunset", Rect(0, 10, 300, 60))
        )
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like this post",
            expectedVisibleText = "Unlike",
            requiredContextText = "Target post: sunset"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
        val unrelated = snapshot(
            element("Unlike", Rect(10, 500, 150, 550), left = 10, top = 500, right = 150, bottom = 550),
            element("Target post: sunset", Rect(0, 10, 300, 60))
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, unrelated))
    }

    @Test fun unrelatedLikedTextElsewhereCannotVerifyLikeAction() {
        val before = snapshot(element("Like", Rect(10, 100, 110, 150), clickable = true, left = 10, top = 100, right = 110, bottom = 150), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val after = snapshot(element("Liked", Rect(10, 500, 110, 550), left = 10, top = 500, right = 110, bottom = 550), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Liked",
            requiredContextText = "Target post: sunset"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun followRequiresFollowingStateNearTheOriginalFollowControl() {
        val before = snapshot(element("Follow", Rect(200, 80, 300, 125), clickable = true, left = 200, top = 80, right = 300, bottom = 125), element("Rahul profile", Rect(0, 10, 300, 60)))
        val after = snapshot(element("Following", Rect(200, 80, 300, 125), clickable = true, left = 200, top = 80, right = 300, bottom = 125), element("Rahul profile", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Follow",
            expectedVisibleText = "Following",
            requiredContextText = "Rahul profile"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
        assertFalse(OperatorPostconditionPolicy.verify(step.copy(expectedVisibleText = "Profile updated"), before, after))
    }

    @Test fun commentMustAppearAsNonEditableContent() {
        val before = snapshot(element("Comment", Rect(0, 0, 100, 40), clickable = true), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Comment",
            expectedVisibleText = "Nice photo!",
            requiredContextText = "Target post: sunset"
        )
        val composerOnly = snapshot(element("Nice photo!", Rect(0, 100, 300, 150), editable = true), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val posted = snapshot(element("Nice photo!", Rect(0, 200, 300, 250)), element("Target post: sunset", Rect(0, 10, 300, 60)))
        assertFalse(OperatorPostconditionPolicy.verify(step, before, composerOnly))
        assertTrue(OperatorPostconditionPolicy.verify(step, before, posted))
    }


    @Test fun shareRequiresNewConfirmationBoundToTheSamePost() {
        val before = snapshot(
            element("Share", Rect(0, 0, 100, 40), clickable = true),
            element("Target post: sunset", Rect(0, 50, 300, 100))
        )
        val after = snapshot(
            element("Shared", Rect(0, 0, 100, 40)),
            element("Target post: sunset", Rect(0, 50, 300, 100))
        )
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Share",
            expectedVisibleText = "Shared",
            requiredContextText = "Target post: sunset"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
        val wrongTarget = snapshot(
            element("Shared", Rect(0, 0, 100, 40)),
            element("Target post: different", Rect(0, 50, 300, 100))
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, wrongTarget))
    }


    @Test fun socialActionCannotVerifyWithoutUniqueTargetContext() {
        val before = snapshot(element("Like", Rect(10, 100, 110, 150), clickable = true))
        val after = snapshot(element("Unlike", Rect(10, 100, 110, 150), clickable = true))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Unlike"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun sendRequiresOneUniqueVisibleRecipientContext() {
        val exact = snapshot(element("Rahul", Rect(10, 10, 160, 50)))
        assertTrue(OperatorPostconditionPolicy.hasUniqueVisibleContext(exact, "Rahul"))
    }

    @Test fun sendRecipientContextFailsClosedWhenMissingDuplicatedOrEditable() {
        val missing = snapshot(element("Hello Rahul", Rect(10, 100, 250, 150)))
        assertFalse(OperatorPostconditionPolicy.hasUniqueVisibleContext(missing, "Rahul"))
        val duplicated = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Rahul", Rect(10, 200, 160, 240))
        )
        assertFalse(OperatorPostconditionPolicy.hasUniqueVisibleContext(duplicated, "Rahul"))
        val composerOnly = snapshot(element("Rahul", Rect(10, 10, 160, 50), editable = true))
        assertFalse(OperatorPostconditionPolicy.hasUniqueVisibleContext(composerOnly, "Rahul"))
        assertFalse(OperatorPostconditionPolicy.hasUniqueVisibleContext(duplicated, ""))
    }
    @Test fun sentMessageMustLeaveComposerAndAppearAsConversationItem() {
        val before = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Send", Rect(0, 0, 80, 40), clickable = true))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send",
            expectedVisibleText = "Hello Rahul",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul"
        )
        val stillInComposer = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Hello Rahul", Rect(0, 100, 300, 150), editable = true)
        )
        val sent = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Hello Rahul", Rect(0, 200, 300, 250), description = "You • Sent")
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, stillInComposer))
        assertTrue(OperatorPostconditionPolicy.verify(step, before, sent))
    }

    @Test fun alternateSendControlLabelsStillUseMessageDeliveryVerification() {
        val before = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Send message now", Rect(0, 0, 140, 40), clickable = true))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send message now",
            expectedVisibleText = "Hello Rahul",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul"
        )
        val sent = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Hello Rahul", Rect(0, 200, 300, 250), description = "You • Sent"))
        assertTrue(OperatorPostconditionPolicy.verify(step, before, sent))
        val composerOnly = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Hello Rahul", Rect(0, 100, 300, 150), editable = true))
        assertFalse(OperatorPostconditionPolicy.verify(step, before, composerOnly))
    }

    @Test fun preexistingConversationMessageCannotProveANewSend() {
        val before = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Send", Rect(0, 0, 80, 40), clickable = true),
            element("Hello Rahul", Rect(0, 200, 300, 250))
        )
        val after = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Send", Rect(0, 0, 80, 40), clickable = true),
            element("Hello Rahul", Rect(0, 200, 300, 250))
        )
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send",
            expectedVisibleText = "Hello Rahul",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun duplicateVisibleCopiesCannotVerifyMessageDelivery() {
        val before = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Send", Rect(0, 0, 80, 40), clickable = true))
        val after = snapshot(
            element("Rahul", Rect(10, 10, 160, 50)),
            element("Hello Rahul", Rect(0, 200, 300, 250)),
            element("Hello Rahul", Rect(0, 270, 300, 320))
        )
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send",
            expectedVisibleText = "Hello Rahul",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun messageVisibleInDifferentPackageCannotVerifyDelivery() {
        val before = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Send", Rect(0, 0, 80, 40), clickable = true))
        val after = snapshot(element("Rahul", Rect(10, 10, 160, 50)), element("Hello Rahul", Rect(0, 200, 300, 250)))
            .copy(packageName = "com.android.systemui")
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Send",
            expectedVisibleText = "Hello Rahul",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun unsupportedOrAmbiguousSocialPostconditionsFailClosed() {
        val before = snapshot(
            element("Like", Rect(0, 0, 100, 40), clickable = true),
            element("Like", Rect(0, 60, 100, 100), clickable = true),
            element("Target post: sunset", Rect(0, 110, 300, 160))
        )
        val after = snapshot(element("Unlike", Rect(0, 0, 100, 40)), element("Target post: sunset", Rect(0, 110, 300, 160)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Unlike"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
        assertFalse(OperatorPostconditionPolicy.verify(step.copy(expectedVisibleText = "Done"), before, after))
    }

    @Test fun explicitlyAuthorizedLikeStillUsesLikeStateVerification() {
        val before = snapshot(element("Like", Rect(10, 100, 110, 150), clickable = true), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val after = snapshot(element("Unlike", Rect(10, 100, 110, 150), clickable = true), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Like",
            expectedVisibleText = "Unlike",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Target post: sunset"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun explicitlyAuthorizedCommentStillUsesPostedContentVerification() {
        val before = snapshot(element("Comment", Rect(0, 0, 100, 40), clickable = true), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val after = snapshot(element("Nice photo!", Rect(0, 200, 300, 250)), element("Target post: sunset", Rect(0, 10, 300, 60)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Comment",
            expectedVisibleText = "Nice photo!",
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Target post: sunset"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun anAlreadyVisiblePostconditionCannotVerifyANewClick() {
        val before = snapshot(
            element("Search results", Rect(0, 100, 220, 150)),
            element("Search", Rect(0, 0, 100, 40), clickable = true)
        )
        val after = snapshot(element("Search results", Rect(0, 100, 220, 150)))
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Search",
            expectedVisibleText = "Search results"
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, after))
    }

    @Test fun fileSelectionRequiresPickerToReturnAndExactNameToBeAttached() {
        val before = snapshot(element("invoice.pdf", Rect(0, 100, 200, 140)))
            .copy(packageName = "com.android.documentsui")
        val attached = snapshot(element("invoice.pdf", Rect(0, 100, 200, 140)))
        val wrongFile = snapshot(element("other.pdf", Rect(0, 100, 200, 140)))
        val step = OperatorStep(
            OperatorActionType.SELECT_FILE,
            target = "invoice.pdf",
            expectedVisibleText = "invoice.pdf"
        )
        assertTrue(OperatorPostconditionPolicy.verify(step, before, attached))
        assertFalse(OperatorPostconditionPolicy.verify(step, before, wrongFile))
        assertFalse(OperatorPostconditionPolicy.verify(step, before, before))
    }


    @Test fun postButtonRequiresTheExactTypedCommentAsNewNonEditableContent() {
        val before = snapshot(
            element("Post", Rect(0, 0, 100, 40), clickable = true),
            element("Target post: sunset", Rect(0, 50, 300, 100))
        )
        val step = OperatorStep(
            OperatorActionType.CLICK_TEXT,
            target = "Post",
            expectedVisibleText = "Comment posted",
            requiredContextText = "Target post: sunset",
            expectedMessageText = "Great work",
            explicitlyAuthorizedByUser = true
        )
        val composerOnly = snapshot(
            element("Comment posted", Rect(0, 80, 300, 105)),
            element("Great work", Rect(0, 110, 300, 160), editable = true),
            element("Target post: sunset", Rect(0, 50, 300, 100))
        )
        val posted = snapshot(
            element("Comment posted", Rect(0, 80, 300, 105)),
            element("Great work", Rect(0, 200, 300, 250)),
            element("Target post: sunset", Rect(0, 50, 300, 100))
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, composerOnly))
        assertTrue(OperatorPostconditionPolicy.verify(step, before, posted))
        val wrongPost = snapshot(
            element("Comment posted", Rect(0, 80, 300, 105)),
            element("Great work", Rect(0, 200, 300, 250)),
            element("Target post: different", Rect(0, 50, 300, 100))
        )
        assertFalse(OperatorPostconditionPolicy.verify(step, before, wrongPost))
    }

}
