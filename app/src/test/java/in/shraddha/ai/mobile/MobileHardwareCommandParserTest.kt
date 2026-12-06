package `in`.shraddha.ai.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileHardwareCommandParserTest {
    @Test fun parsesEnglishAndHindiVolumeAndBrightness() {
        assertEquals(MobileHardwareCommandParser.Command(MobileHardwareCommandParser.Kind.SET_VOLUME, 75),
            MobileHardwareCommandParser.parse("set phone volume 75%"))
        assertEquals(MobileHardwareCommandParser.Command(MobileHardwareCommandParser.Kind.SET_VOLUME, 40),
            MobileHardwareCommandParser.parse("फोन का वॉल्यूम 40 प्रतिशत"))
        assertEquals(MobileHardwareCommandParser.Command(MobileHardwareCommandParser.Kind.SET_BRIGHTNESS, 65),
            MobileHardwareCommandParser.parse("phone brightness 65"))
        assertEquals(MobileHardwareCommandParser.Command(MobileHardwareCommandParser.Kind.SET_BRIGHTNESS, 25),
            MobileHardwareCommandParser.parse("मोबाइल की ब्राइटनेस 25%"))
    }

    @Test fun parsesNamedVolumeStreamsInEnglishAndHindi() {
        assertEquals(
            MobileHardwareCommandParser.Command(
                MobileHardwareCommandParser.Kind.SET_VOLUME, 55,
                volumeStream = MobileHardwareCommandParser.VolumeStream.RING
            ),
            MobileHardwareCommandParser.parse("set ringtone volume 55%")
        )
        assertEquals(
            MobileHardwareCommandParser.Command(
                MobileHardwareCommandParser.Kind.SET_VOLUME, 30,
                volumeStream = MobileHardwareCommandParser.VolumeStream.ALARM
            ),
            MobileHardwareCommandParser.parse("अलार्म वॉल्यूम 30 प्रतिशत")
        )
        assertEquals(MobileHardwareCommandParser.VolumeStream.NOTIFICATION,
            MobileHardwareCommandParser.parse("notification volume 20")?.volumeStream)
        assertEquals(MobileHardwareCommandParser.VolumeStream.CALL,
            MobileHardwareCommandParser.parse("कॉल का वॉल्यूम 40")?.volumeStream)
    }

    @Test fun rejectsOutOfRangeAndMalformedPercentages() {
        assertNull(MobileHardwareCommandParser.parse("phone volume 101"))
        assertNull(MobileHardwareCommandParser.parse("phone brightness -1"))
        assertNull(MobileHardwareCommandParser.parse("phone volume 9x"))
        assertNull(MobileHardwareCommandParser.parse("phone volume"))
    }

    @Test fun parsesTorchAndHardwareStatusInBothLanguages() {
        assertEquals(MobileHardwareCommandParser.Kind.TORCH_ON,
            MobileHardwareCommandParser.parse("टॉर्च चालू करो")?.kind)
        assertEquals(MobileHardwareCommandParser.Kind.TORCH_OFF,
            MobileHardwareCommandParser.parse("flashlight off")?.kind)
        assertEquals(MobileHardwareCommandParser.Kind.STATUS,
            MobileHardwareCommandParser.parse("मोबाइल का स्टेटस बताओ")?.kind)
    }

    @Test fun protectedConnectivityCommandsOnlyRequestSystemPanel() {
        val wifi = MobileHardwareCommandParser.parse("वाईफाई चालू करो")
        assertEquals(MobileHardwareCommandParser.Kind.WIFI_PANEL, wifi?.kind)
        assertTrue(wifi?.requestedEnabled == true)
        val data = MobileHardwareCommandParser.parse("mobile data off")
        assertEquals(MobileHardwareCommandParser.Kind.INTERNET_PANEL, data?.kind)
        assertTrue(data?.requestedEnabled == false)
        assertEquals(MobileHardwareCommandParser.Kind.AIRPLANE_PANEL,
            MobileHardwareCommandParser.parse("airplane mode on")?.kind)
    }

    @Test fun rejectsOversizedAndControlCharacterCommands() {
        assertNull(MobileHardwareCommandParser.parse("x".repeat(161)))
        assertNull(MobileHardwareCommandParser.parse("wifi on" + 0.toChar()))
    }
}
