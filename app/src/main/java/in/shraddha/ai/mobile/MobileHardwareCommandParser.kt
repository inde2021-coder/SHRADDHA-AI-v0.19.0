package `in`.shraddha.ai.mobile

import java.util.Locale

/** Strict, offline parser for the phone hardware controls exposed by Android. */
object MobileHardwareCommandParser {
    enum class Kind { SET_VOLUME, SET_BRIGHTNESS, TORCH_ON, TORCH_OFF, STATUS, WIFI_PANEL, BLUETOOTH_PANEL, INTERNET_PANEL, AIRPLANE_PANEL }
    enum class VolumeStream { MEDIA, RING, ALARM, NOTIFICATION, CALL }
    data class Command(
        val kind: Kind,
        val percent: Int? = null,
        val requestedEnabled: Boolean? = null,
        val volumeStream: VolumeStream = VolumeStream.MEDIA
    )

    fun parse(raw: String): Command? {
        val text = raw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (text.isEmpty() || text.length > 160 || text.any { it.isISOControl() }) return null
        val namedVolumePatterns = listOf(
            Regex("^(?:set )?(?:phone )?(ringtone|ring|alarm|notification|call) volume (100|[0-9]{1,2})%?$"),
            Regex("^(रिंगटोन|रिंग|अलार्म|नोटिफिकेशन|सूचना|कॉल)(?: का)? वॉल्यूम (100|[0-9]{1,2})(?: प्रतिशत|%)?$")
        )
        namedVolumePatterns.forEach { pattern ->
            val match = pattern.matchEntire(text) ?: return@forEach
            val label = match.groupValues[1]
            val percent = match.groupValues[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val stream = when (label) {
                "ringtone", "ring", "रिंगटोन", "रिंग" -> VolumeStream.RING
                "alarm", "अलार्म" -> VolumeStream.ALARM
                "notification", "नोटिफिकेशन", "सूचना" -> VolumeStream.NOTIFICATION
                "call", "कॉल" -> VolumeStream.CALL
                else -> return null
            }
            return Command(Kind.SET_VOLUME, percent, volumeStream = stream)
        }
        val percentPatterns = listOf(
            Regex("^(?:set )?(?:phone )?volume (100|[0-9]{1,2})%?$"),
            Regex("^(?:फोन|मोबाइल) का वॉल्यूम (100|[0-9]{1,2})(?: प्रतिशत|%)?$"),
            Regex("^(?:set )?(?:phone )?brightness (100|[0-9]{1,2})%?$"),
            Regex("^(?:फोन|मोबाइल) की ब्राइटनेस (100|[0-9]{1,2})(?: प्रतिशत|%)?$")
        )
        percentPatterns.forEachIndexed { index, pattern ->
            val match = pattern.matchEntire(text) ?: return@forEachIndexed
            val percent = match.groupValues[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            return Command(if (index < 2) Kind.SET_VOLUME else Kind.SET_BRIGHTNESS, percent)
        }
        return when (text) {
            "flashlight on", "torch on", "टॉर्च चालू करो", "फ्लैशलाइट चालू करो" -> Command(Kind.TORCH_ON)
            "flashlight off", "torch off", "टॉर्च बंद करो", "फ्लैशलाइट बंद करो" -> Command(Kind.TORCH_OFF)
            "mobile hardware status", "phone status", "फोन की जानकारी बताओ", "मोबाइल का स्टेटस बताओ" -> Command(Kind.STATUS)
            "wifi on", "turn wifi on", "wifi off", "turn wifi off", "वाईफाई चालू करो", "वाईफाई बंद करो", "वाई-फाई चालू करो", "वाई-फाई बंद करो" ->
                Command(Kind.WIFI_PANEL, requestedEnabled = text.contains(" on") || text.contains("चालू"))
            "bluetooth on", "turn bluetooth on", "bluetooth off", "turn bluetooth off", "ब्लूटूथ चालू करो", "ब्लूटूथ बंद करो" ->
                Command(Kind.BLUETOOTH_PANEL, requestedEnabled = text.contains(" on") || text.contains("चालू"))
            "mobile data on", "turn mobile data on", "mobile data off", "turn mobile data off", "मोबाइल डेटा चालू करो", "मोबाइल डेटा बंद करो", "डेटा चालू करो", "डेटा बंद करो" ->
                Command(Kind.INTERNET_PANEL, requestedEnabled = text.contains(" on") || text.contains("चालू"))
            "airplane mode on", "turn airplane mode on", "airplane mode off", "turn airplane mode off", "एयरप्लेन मोड चालू करो", "एयरप्लेन मोड बंद करो", "फ्लाइट मोड चालू करो", "फ्लाइट मोड बंद करो" ->
                Command(Kind.AIRPLANE_PANEL, requestedEnabled = text.contains(" on") || text.contains("चालू"))
            else -> null
        }
    }
}
