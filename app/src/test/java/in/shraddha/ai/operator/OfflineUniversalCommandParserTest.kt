package `in`.shraddha.ai.operator

import org.junit.Assert.*
import org.junit.Test

class OfflineUniversalCommandParserTest {
    @Test fun parsesExplicitEnglishAppLaunch() {
        val result = OfflineUniversalCommandParser.parse("open Chrome")
        assertEquals(OperatorActionType.OPEN_APP, result.step?.action)
        assertEquals("Chrome", result.step?.target)
    }

    @Test fun parsesHindiAndHinglishAppLaunch() {
        assertEquals("WhatsApp", OfflineUniversalCommandParser.parse("WhatsApp खोलो").step?.target)
        assertEquals("YouTube", OfflineUniversalCommandParser.parse("YouTube chalu karo").step?.target)
        assertEquals("Chrome", OfflineUniversalCommandParser.parse("open app Chrome").step?.target)
        assertEquals("Chrome", OfflineUniversalCommandParser.parse("Chrome खोल दो").step?.target)
        assertEquals("Camera", OfflineUniversalCommandParser.parse("Camera खोलो").step?.target)
        assertEquals("Camera", OfflineUniversalCommandParser.parse("कैमरा खोलो").step?.target)
        assertEquals("Camera", OfflineUniversalCommandParser.parse("कैमरा खोलो।").step?.target)
    }

    @Test fun parsesExplicitSanskritAppLaunchCommands() {
        assertEquals("Camera", OfflineUniversalCommandParser.parse("चित्रग्राहकं उद्घाटय").step?.target)
        assertEquals("YouTube", OfflineUniversalCommandParser.parse("यूट्यूब उद्घाटय").step?.target)
        assertEquals("WhatsApp", OfflineUniversalCommandParser.parse("व्हाट्सएप उद्घाटय").step?.target)
    }
    @Test fun parsesHindiAndSanskritNavigationCommands() {
        assertEquals(OperatorActionType.HOME, OfflineUniversalCommandParser.parse("होम स्क्रीन पर जाओ").step?.action)
        assertEquals(OperatorActionType.HOME, OfflineUniversalCommandParser.parse("गृहं गच्छ").step?.action)
        assertEquals(OperatorActionType.BACK, OfflineUniversalCommandParser.parse("वापस जाओ").step?.action)
        assertEquals(OperatorActionType.BACK, OfflineUniversalCommandParser.parse("प्रतिगच्छ").step?.action)
        assertEquals(OperatorActionType.HOME, OfflineUniversalCommandParser.parse("गृहं गच्छ।").step?.action)
    }

    @Test fun parsesOnlyVerifiedOfflineGestureCommands() {
        assertEquals(
            OperatorActionType.SWIPE_LEFT,
            OfflineUniversalCommandParser.parse("swipe left until Messages").step?.action
        )
        assertEquals(
            "messages",
            OfflineUniversalCommandParser.parse("swipe left until Messages").step?.expectedVisibleText
        )
        assertEquals(
            OperatorActionType.SWIPE_UP,
            OfflineUniversalCommandParser.parse("ऊपर स्वाइप जब तक संदेश").step?.action
        )
        val longPress = OfflineUniversalCommandParser.parse("long press on More options until Context menu").step
        assertEquals(OperatorActionType.LONG_CLICK, longPress?.action)
        assertEquals("more options", longPress?.target)
        assertEquals("context menu", longPress?.expectedVisibleText)
        assertTrue(longPress?.requiresConfirmation == true)
        assertNull(OfflineUniversalCommandParser.parse("swipe left").step)
        val hindiLongPress = OfflineUniversalCommandParser.parse("More options पर देर तक दबाओ जब तक Context menu").step
        assertEquals(OperatorActionType.LONG_CLICK, hindiLongPress?.action)
        assertEquals("more options", hindiLongPress?.target)
        assertEquals("context menu", hindiLongPress?.expectedVisibleText)
        assertTrue(hindiLongPress?.requiresConfirmation == true)
        assertEquals(OperatorActionType.LONG_CLICK, OfflineUniversalCommandParser.parse("More options को दबाकर रखें जब तक Context menu").step?.action)
        assertNull(OfflineUniversalCommandParser.parse("long press More options").step)
    }

    @Test fun handlesPoliteVoiceAndTextAppRequestsWithoutCloud() {
        assertEquals("Chrome", OfflineUniversalCommandParser.parse("open Chrome please").step?.target)
        assertEquals("Camera", OfflineUniversalCommandParser.parse("मुझे कैमरा खोलना है").step?.target)
        assertEquals("WhatsApp", OfflineUniversalCommandParser.parse("मेरे लिए व्हाट्सएप खोलो प्लीज").step?.target)
        assertNull(OfflineUniversalCommandParser.parse("मुझे सेटिंग खोलना है").step)
        assertNull(OfflineUniversalCommandParser.parse("please explain how to open Chrome").step)
    }

    @Test fun rejectsAmbiguousOrDangerousCommands() {
        assertNull(OfflineUniversalCommandParser.parse("send message to Rahul").step)
        assertNull(OfflineUniversalCommandParser.parse("open Settings").step)
        assertNull(OfflineUniversalCommandParser.parse("open").step)
    }

    @Test fun rejectsOversizedAndControlCharacterTargets() {
        assertNull(OfflineUniversalCommandParser.parse("open " + "A".repeat(100)).step)
        assertNull(OfflineUniversalCommandParser.parse("open Chrome" + '\u0000').step)
    }
}
