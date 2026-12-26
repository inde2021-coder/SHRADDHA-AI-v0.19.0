package `in`.shraddha.ai.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapNavigationCommandParserTest {
    @Test fun parsesEnglishMapSearch() {
        val result = MapNavigationCommandParser.parse("search maps for Jabalpur railway station")
        assertEquals(MapNavigationCommandParser.Mode.SEARCH, result?.mode)
        assertEquals("Jabalpur railway station", result?.destination)
    }

    @Test fun parsesEnglishDirections() {
        val result = MapNavigationCommandParser.parse("navigate to Rani Durgavati Museum")
        assertEquals(MapNavigationCommandParser.Mode.DIRECTIONS, result?.mode)
        assertEquals("Rani Durgavati Museum", result?.destination)
    }

    @Test fun parsesHindiSearchAndDirections() {
        assertEquals(
            MapNavigationCommandParser.Mode.SEARCH,
            MapNavigationCommandParser.parse("मैप पर खोजो सिविक सेंटर")?.mode
        )
        assertEquals(
            "रेलवे स्टेशन",
            MapNavigationCommandParser.parse("रास्ता बताओ रेलवे स्टेशन")?.destination
        )
    }

    @Test fun currentLocationIsRecognizedOnlyForExplicitCommands() {
        assertEquals(
            MapNavigationCommandParser.Mode.CURRENT_LOCATION,
            MapNavigationCommandParser.parse("where am I")?.mode
        )
        assertEquals(
            MapNavigationCommandParser.Mode.CURRENT_LOCATION,
            MapNavigationCommandParser.parse("मेरी लोकेशन बताओ")?.mode
        )
        assertNull(MapNavigationCommandParser.parse("location settings"))
    }

    @Test fun rejectsUnclearUnsafeOrOversizedRequests() {
        assertNull(MapNavigationCommandParser.parse("open maps"))
        assertNull(MapNavigationCommandParser.parse("navigate to https://example.com"))
        assertNull(MapNavigationCommandParser.parse("directions to " + "x".repeat(181)))
        assertNull(MapNavigationCommandParser.parse("search maps for "))
    }
}
