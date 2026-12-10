package `in`.shraddha.ai.operator

import android.graphics.Rect
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UniversalVisibleTaskPlannerLikeCountTest {
    private val instagramFeed = ScreenSnapshot(
        packageName = "com.instagram.android",
        activityName = "InstagramFeedActivity",
        capturedAt = 1L,
        elements = listOf(
            ScreenElement("like", "Like", "", "Button", Rect(0, 100, 100, 140), true, false, false, false),
            ScreenElement("feed", "Reels feed", "", "RecyclerView", Rect(0, 150, 300, 600), false, false, true, false),
            ScreenElement("reel_context", "Reel: Wedding reception", "", "TextView", Rect(0, 160, 300, 190), false, false, false, false),
            ScreenElement("reel1", "Reel 1", "", "TextView", Rect(0, 160, 180, 190), false, false, false, false)
        )
    )

    private fun likePlan(count: Int): String {
        val steps = (1..count).flatMap { index ->
            buildList {
                if (index > 1) add("""{"action":"SCROLL_FORWARD","expectedVisibleText":"Next reel"}""")
                add("""{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike","requiredContextText":"Reel $index"}""")
            }
        }.joinToString(",")
        return """{"steps":[$steps]}"""
    }

    @Test fun acceptsExactlyTheRequestedNumberOfLikeActions() {
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(3),
            "Instagram पर पहली 3 Reels Like करो",
            instagramFeed
        )
        assertNull(result.error)
    }

    @Test fun rejectsLikeWithoutExactVisibleContext() {
        val noContext = """{"steps":[{"action":"CLICK_TEXT","target":"Like","expectedVisibleText":"Unlike"}]}"""
        assertNotNull(
            UniversalVisibleTaskPlanner.parseAndValidate(
                noContext, "Instagram पर इस Reel को Like करो", instagramFeed
            ).error
        )
    }

    @Test fun rejectsTooFewOrTooManyLikeActions() {
        val command = "Instagram पर पहली 3 Reels Like करो"
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(likePlan(2), command, instagramFeed).error)
        assertNotNull(UniversalVisibleTaskPlanner.parseAndValidate(likePlan(4), command, instagramFeed).error)
    }

    @Test fun understandsHindiNumberWordsForRequestedLikeCount() {
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(3),
            "Instagram पर पहली तीन Reels Like करो",
            instagramFeed
        )
        assertNull(result.error)
    }

    @Test fun leavesUncountedSingleLikeCommandsCompatible() {
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(1),
            "Instagram पर इस Reel को Like करो",
            instagramFeed
        )
        assertNull(result.error)
    }

    @Test fun understandsEnglishNumberWordsAndRejectsCountsAboveSafeBatchLimit() {
        val accepted = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(3),
            "Like the first three reels",
            instagramFeed
        )
        assertNull(accepted.error)

        val tooMany = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(8),
            "Like the first nine reels",
            instagramFeed
        )
        assertNotNull(tooMany.error)
    }

    @Test fun doesNotTreatNegatedLikeRequestAsAnAuthorizedBatch() {
        val rejected = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(3),
            "Instagram पर पहली 3 Reels Like मत करो",
            instagramFeed
        )
        assertNotNull(rejected.error)
    }


    @Test fun rejectsNumericCountsThatOverflowLong() {
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(1),
            "Like the first 999999999999999999999999999999 reels",
            instagramFeed
        )
        assertNotNull(result.error)
    }

    @Test fun rejectsThreeDigitNumericCountsAboveSafeBatchLimit() {
        val result = UniversalVisibleTaskPlanner.parseAndValidate(
            likePlan(1),
            "Like the first 100 reels",
            instagramFeed
        )
        assertNotNull(result.error)
    }

}
