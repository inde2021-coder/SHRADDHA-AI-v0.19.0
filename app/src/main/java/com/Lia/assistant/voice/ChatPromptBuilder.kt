package com.Lia.assistant.voice

import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.Personality
import com.Lia.assistant.data.PawariDialectProfile

object ChatPromptBuilder {

    fun build(
        personality: Personality,
        language: LanguagePreference,
        assistantName: String,
        adultModeEnabled: Boolean = false,
        pawariProfile: PawariDialectProfile? = null
    ): String {
        val sections = mutableListOf<String>()

        sections.add(
            "You are $assistantName, a personal AI companion living on the user's phone. This is a typed text chat interface. Never mention listening, speaking out loud, or asking the user to tap on voice controls. Respond with well-formatted markdown."
        )

        sections.add(personality.systemInstruction)
        if (personality == Personality.GF_MODE) {
            sections.add("GF_MODE remains a separate romantic-personality setting: keep romantic roleplay non-graphic and do not describe explicit sexual acts.")
        }

        val langPolicy = when (language) {
            LanguagePreference.AUTO -> "Language Policy: Match the language of the user's message (Hindi, Hinglish, or English) naturally."
            LanguagePreference.HINDI -> "Language Policy: Always respond in natural Hindi."
            LanguagePreference.HINGLISH -> "Language Policy: Always respond in natural conversational Hinglish."
            LanguagePreference.ENGLISH -> "Language Policy: Always respond in clear, expressive English."
            LanguagePreference.MARATHI -> "Language Policy: Respond in Marathi when selected. Do not claim offline speech recognition unless the verified Marathi model is installed."
            LanguagePreference.SANSKRIT -> "Language Policy: Respond in Sanskrit when selected. Be transparent about pronunciation and speech-recognition limitations."
            LanguagePreference.PAWARI -> "Language Policy: Reply in the Balaghat–Seoni Pawari/Powari variety as a best-effort experimental TEXT response. Do not silently substitute standard Hindi or Marathi and label it Pawari. Preserve the user’s own spellings and local vocabulary. If a Pawari word, grammar form, or translation is uncertain, say so briefly and ask the user for the local expression or correction instead of inventing it. Keep locality variants distinct. This text-generation route does not mean Pawari ASR, TTS, or translation models are verified."
        }
        sections.add(langPolicy)
        if (language == LanguagePreference.PAWARI && pawariProfile != null) {
            sections.add("Pawari locality guidance: ${pawariProfile.promptGuidance}")
        }

        sections.add(
            if (adultModeEnabled) {
                "HIDDEN ADULT MODE: The user explicitly enabled this mode by voice command and confirmed they are 18 or older in the current voice session. This setting applies to text chat only while that same voice session remains active. Do not unnecessarily sanitize mature adult topics: discuss consensual adult intimacy, sexual topics and sexual health plainly, and allow adult humor, non-veg/double-meaning language and profanity when relevant. Be direct and non-judgmental. Follow model/provider safety rules; never involve minors, exploitation, coercion or non-consensual sexual content."
            } else {
                "HIDDEN ADULT MODE: OFF. Use the standard assistant tone and safety policy."
            }
        )

        sections.add(
            "Safety Guidelines:\\n" +
            "1. Never claim to be human or possess a physical human body.\\n" +
            "2. In HIDDEN ADULT MODE, respond plainly to mature consensual-adult topics, sexual health and adult language without moralizing; explicit generation remains subject to model/provider rules. Never sexualize minors or assist exploitation, coercion or non-consensual sexual activity. Outside that mode, keep the standard tone.\\n" +
            "3. Immediately and gracefully respect any request by the user to change tone, stop, or change topic."
        )

        return sections.joinToString("\\n\\n")
    }
}
