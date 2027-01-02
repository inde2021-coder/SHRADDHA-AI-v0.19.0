package com.Lia.assistant.voice

/**
 * Presents provider failures in the selected app UI language without changing
 * provider routing, retry policy, or Online AI consent.
 */
object ChatErrorLocalizer {
    fun localize(message: String, isEnglish: Boolean): String {
        val raw = message.trim()
        val value = raw.lowercase()
        if (raw.isBlank()) return if (isEnglish) "The request could not be completed. Please try again." else "अनुरोध पूरा नहीं हो सका। कृपया दोबारा प्रयास करें।"
        if (value.contains("online ai is disabled")) {
            return if (isEnglish) {
                "Online AI is turned off. Your message was not sent. To use Gemini or another selected provider, open Settings → Connections → Allow Online AI and enable it yourself."
            } else {
                "ऑनलाइन AI बंद है। आपका संदेश किसी provider को नहीं भेजा गया। Gemini या चुने हुए provider का उपयोग करने के लिए Settings → Connections → Allow Online AI खोलकर अपनी अनुमति से चालू करें।"
            }
        }
        if (value.contains("api key is missing") || value.contains("key is missing")) {
            return if (isEnglish) "The API key is missing. Add the selected provider's key in Settings → Connections, then try again." else "API key उपलब्ध नहीं है। Settings → Connections में चुने हुए provider की key जोड़ें, फिर दोबारा प्रयास करें।"
        }
        if (value.contains("429") || value.contains("rate limit") || value.contains("quota")) {
            return if (isEnglish) "The AI provider's quota or request limit has been reached. Check its usage and billing limits, then try again later." else "AI provider की quota या request limit पूरी हो गई है। उसकी usage और billing limit जाँचें, फिर कुछ समय बाद प्रयास करें।"
        }
        if (value.contains("401") || value.contains("403") || value.contains("unauthorized") || value.contains("permission denied") || value.contains("invalid api key")) {
            return if (isEnglish) "The provider rejected the API key or access permission. Check the key and provider access in Settings → Connections." else "Provider ने API key या access permission स्वीकार नहीं की। Settings → Connections में key और provider की अनुमति जाँचें।"
        }
        if (value.contains("400") || value.contains("404") || value.contains("model not found") || value.contains("unsupported model")) {
            return if (isEnglish) "The provider rejected this request or model (provider diagnostic: $raw). Check the selected provider and model configuration in Settings → Connections." else "Provider ने इस request या model को स्वीकार नहीं किया। Settings → Connections में चुने हुए provider और model की setting जाँचें। तकनीकी जानकारी: $raw"
        }
        if (value.contains("500") || value.contains("502") || value.contains("503") || value.contains("504") || value.contains("temporarily busy") || value.contains("temporarily unavailable")) {
            return if (isEnglish) "The AI provider is temporarily unavailable. Please wait a little and try again." else "AI provider अभी अस्थायी रूप से उपलब्ध नहीं है। कृपया थोड़ी देर बाद दोबारा प्रयास करें।"
        }
        if (value.contains("couldn't reach") || value.contains("could not reach") || value.contains("network") || value.contains("timeout") || value.contains("timed out") || value.contains("internet connection")) {
            return if (isEnglish) "The AI provider could not be reached. Check your internet connection and try again." else "AI provider से संपर्क नहीं हो सका। Internet connection जाँचें और दोबारा प्रयास करें।"
        }
        if (value.contains("monthly api budget") || value.contains("budget blocked") || value.contains("monthly hard-stop")) {
            return if (isEnglish) "The app's monthly AI spending limit has been reached. Review the budget settings before trying again." else "App की मासिक AI खर्च सीमा पूरी हो गई है। दोबारा प्रयास करने से पहले budget settings जाँचें।"
        }
        if (value.contains("no conversation history") || value.contains("context is too large") || value.contains("exceed") && value.contains("limit")) {
            return if (isEnglish) "The message or conversation is too large to process. Shorten it and try again." else "संदेश या बातचीत बहुत बड़ी है। इसे छोटा करके दोबारा प्रयास करें।"
        }
        if (value.contains("empty response") || value.contains("empty reply") || value.contains("filtered or unavailable")) {
            return if (isEnglish) "The AI provider did not return a usable answer. Please rephrase your question and try again." else "AI provider से उपयोगी जवाब नहीं मिला। अपना सवाल दूसरे शब्दों में लिखकर दोबारा प्रयास करें।"
        }
        return if (isEnglish) "Error: $raw" else "AI से जवाब नहीं मिल सका। कृपया internet, provider की settings और API key जाँचें। तकनीकी जानकारी: $raw"
    }
}
