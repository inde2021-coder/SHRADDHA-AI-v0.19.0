package `in`.shraddha.ai.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class MobileAppMatchPolicyTest {
    @Test fun exactMatchWinsOverPartialMatches() {
        assertEquals(MobileAppMatchPolicy.Result.Unique(1),
            MobileAppMatchPolicy.resolve("Maps", listOf("Google Maps Go", "Maps", "Maps Lite")))
    }
    @Test fun partialMatchesRequireExplicitChoice() {
        assertEquals(MobileAppMatchPolicy.Result.Ambiguous(listOf(0, 1)),
            MobileAppMatchPolicy.resolve("photo", listOf("Photo Editor", "Photo Gallery")))
    }
    @Test fun tooManyMatchesAreNotSilentlyTruncated() {
        assertEquals(MobileAppMatchPolicy.Result.TooManyMatches(10),
            MobileAppMatchPolicy.resolve("notes", (1..10).map { "Notes $it" }))
    }
    @Test fun invalidQueryFailsClosed() {
        assertEquals(MobileAppMatchPolicy.Result.NoMatch, MobileAppMatchPolicy.resolve("", listOf("Maps")))
        assertEquals(MobileAppMatchPolicy.Result.NoMatch, MobileAppMatchPolicy.resolve("x".repeat(61), listOf("Maps")))
    }
}
