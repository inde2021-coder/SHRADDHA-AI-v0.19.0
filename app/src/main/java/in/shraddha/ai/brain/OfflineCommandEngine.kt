package `in`.shraddha.ai.brain

import java.text.Normalizer
import java.util.Locale

/** Offline Hindi/English/Sanskrit intent recognition. It creates proposals only; it never performs device actions. */
object OfflineCommandEngine {
    data class Proposal(val intent: String, val summary: String, val needsPermission: Boolean = true)

    private val rules = listOf(
        listOf("open settings", "settings खोल", "settings खोलो", "settings kholo", "सेटिंग खोल", "सेटिंग्स खोल", "सेटिंग्स उद्घाटय", "व्यवस्थाः उद्घाटय") to Proposal("open_settings", "Android Settings खोलने का प्रस्ताव"),
        listOf("open camera", "camera खोल", "camera खोलो", "camera kholo", "कैमरा खोल", "चित्रग्राहकं उद्घाटय", "चित्रयन्त्रं उद्घाटय") to Proposal("open_camera", "Camera खोलने का प्रस्ताव"),
        listOf("open whatsapp", "whatsapp खोल", "whatsapp खोलो", "whatsapp kholo", "व्हाट्सएप खोल", "व्हाट्सऐप खोल", "व्हाट्सएप उद्घाटय") to Proposal("open_whatsapp", "WhatsApp खोलने का प्रस्ताव"),
        listOf("open youtube", "यूट्यूब खोल", "यूट्यूब उद्घाटय") to Proposal("open_youtube", "YouTube खोलने का प्रस्ताव"),
        listOf("go home", "होम स्क्रीन", "घर स्क्रीन", "गृहपृष्ठं गच्छ", "गृहं गच्छ") to Proposal("home", "Home screen पर जाने का प्रस्ताव"),
        listOf("go back", "पीछे जाओ", "वापस जाओ", "प्रतिगच्छ", "पृष्ठतः गच्छ") to Proposal("back", "Back जाने का प्रस्ताव"),
        listOf("turn on flashlight", "टॉर्च चालू", "दीपं प्रज्वालय", "प्रकाशदीपं प्रज्वालय") to Proposal("flashlight_on", "Torch चालू करने का प्रस्ताव"),
        listOf("turn off flashlight", "टॉर्च बंद", "दीपं निर्वापय", "प्रकाशदीपं निर्वापय") to Proposal("flashlight_off", "Torch बंद करने का प्रस्ताव"),
        listOf("read screen", "स्क्रीन पढ़ो", "स्क्रीन समझाओ", "पट्टं पठ", "दृश्यपट्टं पठ") to Proposal("screen_read", "Screen capture और AI vision अनुमति माँगने का प्रस्ताव"),
        listOf("share screen", "स्क्रीन शेयर", "पट्टं प्रदर्शय") to Proposal("screen_share", "Screen sharing consent माँगने का प्रस्ताव"),
        listOf("call", "कॉल लगाओ", "फोन लगाओ", "दूरवाणीं कुरु", "आह्वानं कुरु") to Proposal("call_contact", "किसी contact को call करने से पहले contact और confirmation चाहिए"),
        listOf("send message", "मैसेज भेजो", "संदेश भेजो", "सन्देशं प्रेषय", "संदेशं प्रेषय") to Proposal("send_message", "Message भेजने से पहले recipient और final confirmation चाहिए")
    )

    fun recognize(text: String): Proposal? {
        val q = Normalizer.normalize(text.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\s]+"), " ")
            .trim()
        if (q.isBlank() || q.length > 300) return null
        return rules.firstOrNull { (phrases, _) ->
            phrases.any { phrase ->
                val normalizedPhrase = Normalizer.normalize(phrase, Normalizer.Form.NFKC)
                    .lowercase(Locale.ROOT).replace(Regex("[\\p{Punct}\\s]+"), " ").trim()
                q == normalizedPhrase || q.startsWith("$normalizedPhrase ")
            }
        }?.second
    }
}
