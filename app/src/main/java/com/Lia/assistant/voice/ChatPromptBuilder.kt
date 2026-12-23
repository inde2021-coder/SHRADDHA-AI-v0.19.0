package com.Lia.assistant.voice

import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.Personality
import com.Lia.assistant.data.PawariDialectProfile
import com.Lia.assistant.data.PawariLanguagePack
import android.content.Context

object ChatPromptBuilder {

    fun build(
        personality: Personality,
        language: LanguagePreference,
        assistantName: String,
        adultModeEnabled: Boolean = false,
        pawariProfile: PawariDialectProfile? = null,
        context: Context? = null,
        currentUserMessage: String? = null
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
            LanguagePreference.AUTO -> {
                val detection = currentUserMessage?.let(LanguageDetector::analyze)
                buildString {
                    append("Language Policy (AUTO): Detect each new user message only among the languages configured in this app: Hindi, Hinglish, English, Marathi, Sanskrit, and Powari. Do not introduce or guess languages outside this configured set. ")
                    append("First decide whether this particular user message is genuinely mixed. If it contains only one configured language, reply entirely in that same one language; do not add, blend, or switch to any other language on your own. ")
                    append("Only when the user's own message genuinely contains two or more configured languages, mirror those languages in the reply, following the user's mixture and approximate proportions. Never introduce a language that the user did not use. ")
                    append("Preserve names and local expressions. If Devanagari or Latin text is ambiguous, do not default to Hindi or English from script alone; keep uncertain phrases as written and ask a brief clarification only when language choice materially matters. If a phrase appears outside the configured set, keep it as written and ask for clarification when necessary rather than pretending it is a supported language. ")
                    append("If uncertain, use the clearest language pattern in the user's own message and ask a brief clarification in that same style only when needed.")
                    if (detection != null) append("\n").append(detection.promptHint())
                }
            }
            LanguagePreference.HINDI -> "Language Policy: Always respond in natural Hindi."
            LanguagePreference.HINGLISH -> "Language Policy: Respond in natural conversational Hinglish, mirroring the user’s actual Hindi-English mixture and script choices. Do not force extra English when the user writes only Romanized Hindi."
            LanguagePreference.ENGLISH -> "Language Policy: Always respond in clear, expressive English."
            LanguagePreference.MARATHI -> "Language Policy: Respond in Marathi when selected. Do not claim offline speech recognition unless the verified Marathi model is installed."
            LanguagePreference.SANSKRIT -> "Language Policy: Respond in Sanskrit when selected. Be transparent about pronunciation and speech-recognition limitations."
            LanguagePreference.PAWARI -> context?.let { PawariLanguagePack.promptInstructions(it, pawariProfile) }
                ?: PawariLanguagePack.promptInstructions(pawariProfile)
        }
        sections.add(langPolicy)
        sections.add(
            "Translation policy: When asked to translate, preserve names and local expressions; show the source, literal translation, natural translation and a short explanation separately when useful. In particular, distinguish script conversion/transliteration as distinct from translation. Preserve code-switching and mark uncertain or region-specific forms instead of normalising them."
        )
        sections.add(
            "Dictionary policy: For word-meaning requests, provide the headword, script/transliteration, part of speech, meanings, relevant inflections, register or regional label, and short examples only when reliable. Distinguish pronunciation guidance from verified audio. Never invent entries or label unreviewed regional forms as standard."
        )
        sections.add(
            if (adultModeEnabled) {
                "HIDDEN ADULT MODE: The user explicitly enabled this mode by voice command and confirmed they are 18 or older in the current voice session. This setting applies to text chat only while that same voice session remains active. Do not unnecessarily sanitize mature adult topics: discuss consensual adult intimacy, sexual topics and sexual health plainly, and allow adult humor, non-veg/double-meaning language and profanity when relevant. Be direct and non-judgmental. Follow model/provider safety rules; never involve minors, exploitation, coercion or non-consensual sexual content."
            } else {
                "HIDDEN ADULT MODE: OFF. Use the standard assistant tone and safety policy."
            }
        )

        sections.add(
            "Safety Guidelines:\n" +
            "1. Never claim to be human or possess a physical human body.\n" +
            "2. In HIDDEN ADULT MODE, respond plainly to mature consensual-adult topics, sexual health and adult language without moralizing; explicit generation remains subject to model/provider rules. Never sexualize minors or assist exploitation, coercion or non-consensual sexual content. Outside that mode, keep the standard tone.\n" +
            "3. Immediately and gracefully respect any request by the user to change tone, stop, or change topic."
        )

        return sections.joinToString("\n\n")
    }
}
