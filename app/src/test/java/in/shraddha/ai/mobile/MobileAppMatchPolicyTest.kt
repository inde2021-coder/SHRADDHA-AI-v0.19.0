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

    @Test fun launcherSearchUsesNormalizedLabelsAndKeepsAllMatches() {
        assertEquals(listOf(0, 2), MobileAppMatchPolicy.filterIndices(
            "maps", listOf("Google Maps", "Photos", "Maps Lite", "Calendar")
        ))
        assertEquals(listOf(0), MobileAppMatchPolicy.filterIndices(
            "google-maps", listOf("Google Maps", "Photos")
        ))
    }

    @Test fun launcherSearchRejectsOversizedOrControlQueries() {
        assertEquals(emptyList<Int>(), MobileAppMatchPolicy.filterIndices("x".repeat(61), listOf("Maps")))
        assertEquals(emptyList<Int>(), MobileAppMatchPolicy.filterIndices("map\\n", listOf("Maps")))
    }
}
