package `in`.shraddha.ai.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobileNavigationCommandParserTest {
    @Test fun parsesBackAndHomeInHindiAndEnglish() {
        assertEquals(MobileNavigationCommandParser.Action.BACK, MobileNavigationCommandParser.parse("go back"))
        assertEquals(MobileNavigationCommandParser.Action.BACK, MobileNavigationCommandParser.parse("वापस जाओ"))
        assertEquals(MobileNavigationCommandParser.Action.HOME, MobileNavigationCommandParser.parse("home screen"))
        assertEquals(MobileNavigationCommandParser.Action.HOME, MobileNavigationCommandParser.parse("होम स्क्रीन खोलो"))
    }

    @Test fun parsesScrollDirectionsInHindiAndEnglish() {
        assertEquals(MobileNavigationCommandParser.Action.SCROLL_FORWARD, MobileNavigationCommandParser.parse("scroll down"))
        assertEquals(MobileNavigationCommandParser.Action.SCROLL_FORWARD, MobileNavigationCommandParser.parse("नीचे स्क्रॉल करो"))
        assertEquals(MobileNavigationCommandParser.Action.SCROLL_BACKWARD, MobileNavigationCommandParser.parse("scroll up"))
        assertEquals(MobileNavigationCommandParser.Action.SCROLL_BACKWARD, MobileNavigationCommandParser.parse("ऊपर स्क्रॉल करो"))
    }

    @Test fun rejectsAmbiguousUnboundedOrControlInput() {
        assertNull(MobileNavigationCommandParser.parse("scroll"))
        assertNull(MobileNavigationCommandParser.parse("delete everything"))
        assertNull(MobileNavigationCommandParser.parse("x".repeat(101)))
        assertNull(MobileNavigationCommandParser.parse("go back" + 0.toChar()))
    }
}
