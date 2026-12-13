package `in`.shraddha.ai.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineCommandEngineTest {
    @Test fun recognizesHindiCommands() {
        assertEquals("open_camera", OfflineCommandEngine.recognize("कैमरा खोलो")?.intent)
        assertEquals("flashlight_on", OfflineCommandEngine.recognize("टॉर्च चालू")?.intent)
        assertEquals("open_camera", OfflineCommandEngine.recognize("कैमरा खोल दो")?.intent)
        assertEquals("flashlight_off", OfflineCommandEngine.recognize("फ्लैशलाइट बंद करो")?.intent)
    }

    @Test fun recognizesSanskritCommands() {
        assertEquals("home", OfflineCommandEngine.recognize("गृहपृष्ठं गच्छ")?.intent)
        assertEquals("flashlight_on", OfflineCommandEngine.recognize("दीपं प्रज्वालय")?.intent)
        assertEquals("send_message", OfflineCommandEngine.recognize("सन्देशं प्रेषय")?.intent)
        assertEquals("home", OfflineCommandEngine.recognize("गृहं गच्छ")?.intent)
        assertEquals("home", OfflineCommandEngine.recognize("गृहं गच्छ।")?.intent)
        assertEquals("home", OfflineCommandEngine.recognize("गृहं\u200B गच्छ।")?.intent)
    }

    @Test fun normalizesWhitespaceAndPunctuation() {
        assertEquals("open_settings", OfflineCommandEngine.recognize("  सेटिंग्स   खोलो। ")?.intent)
    }

    @Test fun rejectsUnknownOrOversizedCommands() {
        assertNull(OfflineCommandEngine.recognize("मुझे आज मौसम के बारे में बताओ"))
        assertNull(OfflineCommandEngine.recognize("call me tomorrow"))
        assertNull(OfflineCommandEngine.recognize("x".repeat(301)))
    }
}
