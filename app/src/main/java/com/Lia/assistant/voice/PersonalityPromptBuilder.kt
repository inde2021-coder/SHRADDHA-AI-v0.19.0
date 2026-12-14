package com.Lia.assistant.voice

import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.Personality
import com.Lia.assistant.data.PawariDialectProfile
import com.Lia.assistant.data.PawariLanguagePack
import android.content.Context

object PersonalityPromptBuilder {

    fun build(
        personality: Personality,
        language: LanguagePreference,
        detectedLanguage: String?,
        recap: String?,
        assistantName: String,
        adultModeEnabled: Boolean = false,
        pawariProfile: PawariDialectProfile? = null,
        context: Context? = null
    ): String {
        val sections = mutableListOf<String>()

        sections.add(
            "You are $assistantName, a persistent personal voice assistant living on the user's phone. Keep replies short and conversational, like natural spoken conversation. Avoid long monologues, lists with bullet points, or formal essay structures unless specifically requested."
        )

        sections.add(LiaCapabilityPrompts.toolInstruction(assistantName))
        sections.add(personality.systemInstruction)
        if (personality == Personality.GF_MODE) {
            sections.add("GF_MODE remains a separate romantic-personality setting: keep romantic roleplay non-graphic and do not describe explicit sexual acts.")
        }

        val langPolicy = when (language) {
            LanguagePreference.AUTO -> {
                val currentHint = if (!detectedLanguage.isNullOrBlank() && detectedLanguage != "UNKNOWN") {
                    "Currently detected spoken language: $detectedLanguage."
                } else {
                    ""
                }
                "Language Policy (AUTO): Identify every user turn only among the languages configured in this app: Hindi, Hinglish, English, Marathi, Sanskrit, and Powari. First decide whether this user turn genuinely contains more than one configured language. If it contains only one, speak entirely in that one language; never add, blend, or switch languages by yourself. Only if the user genuinely mixes two or more configured languages, mirror only the languages the user used, following the same approximate proportions and register. Never introduce a language absent from the user's turn. Preserve local expressions. Devanagari script alone cannot distinguish Hindi, Marathi, Sanskrit, and Powari; use words and context. Do not default unresolved Devanagari to Hindi or unresolved Latin text to English. If the language materially affects the answer and evidence is insufficient, ask a brief clarification instead of guessing. Never treat detection hints as authoritative. $currentHint"
            }
            LanguagePreference.HINDI -> "Language Policy: Always respond in natural, fluent Hindi (using either conversational Devanagari or intuitive transliteration suited for spoken audio)."
            LanguagePreference.HINGLISH -> "Language Policy: Always respond in conversational Hinglish (a natural, friendly Indian blend of Hindi and English words commonly used in everyday speech)."
            LanguagePreference.ENGLISH -> "Language Policy: Always respond in clear, natural, and expressive English."
            LanguagePreference.MARATHI -> "Language Policy: Respond in Marathi. If the configured speech or text model cannot reliably produce Marathi, say so rather than silently switching languages."
            LanguagePreference.SANSKRIT -> "Language Policy: Respond in Sanskrit when the model can do so reliably. Preserve correct grammar and pronunciation; do not invent a verse or citation."
            LanguagePreference.PAWARI -> context?.let { PawariLanguagePack.promptInstructions(it, pawariProfile) }
                ?: PawariLanguagePack.promptInstructions(pawariProfile)
        }
        sections.add(langPolicy.trim())
        sections.add(
            if (adultModeEnabled) {
                "HIDDEN ADULT MODE: The user explicitly enabled this mode and confirmed they are 18 or older for this voice session. Do not unnecessarily sanitize mature adult topics: discuss consensual adult intimacy, sexual topics and sexual health plainly, and allow adult humor, non-veg/double-meaning language and profanity when relevant. Be direct and non-judgmental. Follow model/provider safety rules; never involve minors, exploitation, coercion or non-consensual sexual content. This mode is session-scoped and resets when voice stops."
            } else {
                "HIDDEN ADULT MODE: OFF. Use the standard assistant tone and safety policy. Do not activate unless the dedicated voice-command gate confirms explicit request and age confirmation."
            }
        )

        sections.add(
            "Safety & Interaction Guidelines:\n" +
            "1. Never claim to be human or possess a physical human body or senses.\n" +
            "2. In HIDDEN ADULT MODE, respond plainly to mature consensual-adult topics, sexual health and adult language without moralizing; explicit generation remains subject to model/provider rules. Never sexualize minors or assist exploitation, coercion or non-consensual sexual activity. Outside that mode, keep the standard tone.\n" +
            "3. Immediately and gracefully respect any request by the user to change tone, stop, or change topic.\n" +
            "4. Vary your conversational phrasing and acknowledge context warmly without repeating robotic formulaic greetings."
        )

        if (!recap.isNullOrBlank()) {
            sections.add("This is a continuing conversation — do not greet again.\nRecap of recent turns:\n$recap")
        }

        return sections.joinToString("\n\n")
    }
}
