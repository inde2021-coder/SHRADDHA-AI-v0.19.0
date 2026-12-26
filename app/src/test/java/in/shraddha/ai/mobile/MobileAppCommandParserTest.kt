package `in`.shraddha.ai.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobileAppCommandParserTest {
    @Test fun parsesEnglishLaunchPhrases() {
        assertEquals("WhatsApp", (MobileAppCommandParser.parse("open app WhatsApp") as MobileAppCommandParser.Action.LAUNCH_APP).name)
        assertEquals("YouTube", (MobileAppCommandParser.parse("launch YouTube") as MobileAppCommandParser.Action.LAUNCH_APP).name)
    }
    @Test fun parsesHindiLaunchPhrase() {
        assertEquals("व्हाट्सऐप", (MobileAppCommandParser.parse("ऐप खोलो व्हाट्सऐप") as MobileAppCommandParser.Action.LAUNCH_APP).name)
        assertEquals("कैमरा", (MobileAppCommandParser.parse("खोलो कैमरा") as MobileAppCommandParser.Action.LAUNCH_APP).name)
    }
    @Test fun parsesLauncherCommands() {
        assertEquals(MobileAppCommandParser.Action.SHOW_LAUNCHER, MobileAppCommandParser.parse("सभी ऐप दिखाओ"))
        assertEquals(MobileAppCommandParser.Action.SHOW_LAUNCHER, MobileAppCommandParser.parse("list apps"))
    }
    @Test fun rejectsAmbiguousOrUnsafeCommands() {
        assertNull(MobileAppCommandParser.parse("open"))
        assertNull(MobileAppCommandParser.parse("open settings"))
        assertNull(MobileAppCommandParser.parse("open app "))
        assertNull(MobileAppCommandParser.parse("open app " + "x".repeat(121)))
        assertNull(MobileAppCommandParser.parse("open app hi" + 10.toChar() + "there"))
    }
}
