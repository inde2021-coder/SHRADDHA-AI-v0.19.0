package com.Lia.assistant.voice

/** Localizes common voice-session states while preserving unknown technical diagnostics. */
internal object VoiceStatusLocalizer {
    private val hindiText = Regex("[\\u0900-\\u097F]")

    private val hindiMessages = mapOf(
        "Ready to talk" to "बात करने के लिए तैयार",
        "Connecting..." to "कनेक्ट हो रहा है...",
        "Enable Online AI in Settings" to "सेटिंग्स में Online AI चालू करें",
        "Microphone permission required" to "माइक्रोफ़ोन की अनुमति आवश्यक है",
        "Online AI is disabled. Enable Allow Online AI in Settings > Connections before starting cloud voice." to "Cloud voice शुरू करने के लिए Settings > Connections में Allow Online AI चालू करें।",
        "Microphone permission is required before starting a voice session." to "वॉइस शुरू करने से पहले माइक्रोफ़ोन की अनुमति दें।",
        "Microphone permission is required for offline voice." to "ऑफलाइन वॉइस के लिए माइक्रोफ़ोन की अनुमति दें।",
        "Online AI consent is off. The cloud voice session was stopped." to "Online AI की अनुमति बंद है। Cloud voice session रोक दिया गया।",
        "Online AI consent was revoked during connection. Cloud voice was stopped." to "कनेक्शन के दौरान Online AI की अनुमति वापस ली गई। Cloud voice रोक दी गई।",
        "Online AI consent was revoked before voice connection." to "वॉइस कनेक्शन से पहले Online AI की अनुमति वापस ली गई।",
        "Speaker session is unavailable." to "स्पीकर session उपलब्ध नहीं है।",
        "Speaker playback failed." to "स्पीकर पर आवाज़ चल नहीं सकी।",
        "Microphone permission was revoked. Re-enable it to continue." to "माइक्रोफ़ोन की अनुमति हट गई है। जारी रखने के लिए इसे फिर से दें।",
        "Microphone interrupted; reconnecting..." to "माइक्रोफ़ोन में रुकावट आई है; फिर से कनेक्ट हो रहा है...",
        "Online AI disabled" to "Online AI बंद है",
        "Voice setup failed • check Secure Backend settings" to "वॉइस सेटअप विफल • Secure Backend सेटिंग जाँचें",
        "Voice connection unavailable; retrying automatically" to "वॉइस कनेक्शन उपलब्ध नहीं है; अपने-आप दोबारा प्रयास हो रहा है",
        "Listening..." to "सुन रही हूँ...",
        "Speaker unavailable • reconnecting" to "स्पीकर उपलब्ध नहीं है • दोबारा कनेक्ट हो रहा है",
        "Working on it..." to "काम कर रही हूँ...",
        "Encrypted conversation memory is unavailable; saved context was not loaded." to "एन्क्रिप्टेड बातचीत स्मृति उपलब्ध नहीं है; पुराना संदर्भ लोड नहीं हुआ।",
        "People Memory sharing preference could not be verified; saved people were not shared." to "People Memory साझा करने की अनुमति जाँची नहीं जा सकी; कोई सेव की गई जानकारी साझा नहीं हुई।",
        "Charvi unavailable; using the configured local voice..." to "Charvi उपलब्ध नहीं; सेट की गई स्थानीय आवाज़ इस्तेमाल हो रही है...",
        "Microphone muted" to "माइक्रोफ़ोन म्यूट है",
        "Reconnecting..." to "दोबारा कनेक्ट हो रहा है..."
    )

    fun localize(value: String?, isEnglish: Boolean): String? {
        if (value.isNullOrBlank() || isEnglish || hindiText.containsMatchIn(value)) return value
        hindiMessages[value]?.let { return it }
        Regex("^(.+) is speaking\\.\\.\\.$").matchEntire(value)?.let {
            return "${it.groupValues[1]} बोल रही है..."
        }
        Regex("^Preparing (.+)'s voice\\.\\.\\.$").matchEntire(value)?.let {
            return "${it.groupValues[1]} की आवाज़ तैयार हो रही है..."
        }
        Regex("^Reconnecting \\(attempt (\\d+)\\)\\.\\.\\.$").matchEntire(value)?.let {
            return "दोबारा कनेक्ट हो रहा है (प्रयास ${it.groupValues[1]})..."
        }
        Regex("^(.+) voice engine setup required — no Google voice fallback$").matchEntire(value)?.let {
            return "${it.groupValues[1]} की voice engine सेटअप आवश्यक है — Google voice fallback उपलब्ध नहीं है।"
        }
        return value
    }

    fun localizeError(value: String?, isEnglish: Boolean): String? {
        val localized = localize(value, isEnglish) ?: return null
        if (isEnglish || hindiText.containsMatchIn(localized)) return localized
        return "वॉइस त्रुटि: $localized"
    }
}
