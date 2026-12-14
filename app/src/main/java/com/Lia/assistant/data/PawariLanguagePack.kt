package com.Lia.assistant.data

/**
 * Runtime contract for the 36-kul Powar/Panwar community Powari language option across Balaghat, Seoni, Gondia and Bhandara.
 *
 * This is deliberately a language-support layer, not a fabricated dictionary or
 * acoustic model. Local expressions must come from speakers and stay tagged with
 * their locality. ASR/TTS capabilities are reported separately from text prompting.
 */
object PawariLanguagePack {
    const val LANGUAGE_ID = "pwr" // ISO 639-3 Powari code; keep the internal and standard IDs aligned.
    const val ISO_639_3 = "pwr"
    const val DISPLAY_NAME = "पोवारी / Powari (36 कुल परमार/पंवार समाज)"
    const val SCRIPT_NAME = "देवनागरी"
    const val DATASET_ID = "powari-36-kul-panwar-balaghat-seoni-gondia-bhandara"

    enum class CapabilityState {
        EXPERIMENTAL_TEXT_WITH_CONFIGURED_PROVIDER,
        COMMUNITY_VALIDATION_REQUIRED,
        NOT_AVAILABLE
    }

    data class Capability(
        val textGeneration: CapabilityState,
        val liveAudioRecognition: CapabilityState,
        val offlineAudioRecognition: CapabilityState,
        val speechSynthesis: CapabilityState,
        val translation: CapabilityState
    )

    /**
     * Do not advertise native Pawari ASR/TTS until an identified, licensed,
     * locality-labelled model has passed native-speaker evaluation.
     */
    val currentCapability = Capability(
        textGeneration = CapabilityState.EXPERIMENTAL_TEXT_WITH_CONFIGURED_PROVIDER,
        liveAudioRecognition = CapabilityState.COMMUNITY_VALIDATION_REQUIRED,
        offlineAudioRecognition = CapabilityState.NOT_AVAILABLE,
        speechSynthesis = CapabilityState.NOT_AVAILABLE,
        translation = CapabilityState.COMMUNITY_VALIDATION_REQUIRED
    )

    fun promptInstructions(locality: PawariDialectProfile?): String = buildString {
        appendLine("LANGUAGE MODE: Powari (पोवारी) of the 36-kul Parmar/Powar/Panwar community is selected as a distinct community language, not as a decorative label.")
        appendLine("Write in the user's Powari variety first. Do not silently replace Powari with standard Hindi, Marathi, or Hinglish.")
        appendLine("Use Devanagari unless the user asks for Roman transliteration; preserve the user's own spellings and forms.")
        appendLine("Target community: the 36-kul Parmar/परमार–Powar/पंवार community of the Wainganga region. Supported locality partitions are Balaghat and Seoni (Madhya Pradesh), and Gondia and Bhandara (Maharashtra). Keep all four locality partitions separate; never assume one district phrase or pronunciation is verified in another.")
        appendLine("Use only speaker-confirmed expressions supplied in the current conversation or an explicitly shared, licensed, reviewed speaker phrasebook.")
        appendLine("The bundled Pawari Gyandeep (2021) excerpt is a separate book-sourced reference list of occupations, place/nature terms, antonyms and synonyms (printed pages 195–198). It may be used for explicit word/source lookup as a quoted book candidate, but it is not locality-verified or speaker-verified; do not use it as proof of a modern Balaghat, Seoni, Gondia or Bhandara form, and do not generate fluent sentences from isolated glossary entries. Prefer local speaker corrections.")
        appendLine("Open Bible Stories (pwr) is a separately labelled reading resource under CC BY-SA 4.0, not an approved conversational corpus for the Balaghat, Seoni, Gondia or Bhandara locality profiles; its listed aliases include other varieties. Do not learn or imitate its forms as local Powari until speakers confirm them.")
        appendLine("The book पोवारी हाना is a proverb collection/source lead; do not reproduce its proverbs or use them for model training without permission from the rights holder.")
        appendLine("पवारी ज्ञानदीप by Dr. Gyaneshwar Bapuji Tembhare (first edition 2011; Archive record 2021) contains three Powari sections: language/grammar, folk literature and glossary. The grammar chapter has been reviewed as a source and summarized below; the summary is a secondary reference, not a claim of modern locality-wide consensus. The book also cites the 2011 Powar Jagruti article 'पवारी बोली' and Dr. S. B. Kulkarni's 1974 work 'पवारी बोली' (Nagpur University) as further research leads. Do not reproduce long passages or train on the book without rights-holder permission.")
        appendLine("These bibliography references are research leads, not word entries or grammar rules.")
        appendLine("Historical 1904 Balaghat specimen candidates are research leads only; they are not verified modern Powari vocabulary and must never be treated as production training data without local speaker review.")
        appendLine("The in-app 60-word reference list comes from LanguageKnow / CLDF LSI v1.1 historical Grierson-derived forms and is marked awaiting native-speaker review. It is for lookup and community correction only; do not present a candidate as a verified modern Balaghat or Seoni translation.")
        appendLine("Open Bible Stories pwr includes 50 source audio recordings in its Door43 release; the public reading page currently exposes 48 translated story texts. These are listening/reference resources, not a validated local speech corpus or speaker-cloning permission.")
        appendLine("Use the community-preferred display name Powari (पोवारी). The target is the Powari spoken by the 36-kul Parmar/Powar/Panwar community across Balaghat, Seoni, Gondia and Bhandara. Pawari is a search spelling only; do not merge unrelated Datia/Bundeli Pawari, Bhoyari as a separate community variety, or generic Pawri/Bhili data.")
        appendLine("Do not invent vocabulary, conjugations, grammar rules, proverbs, or translations. If you cannot express a thought reliably, say briefly that the Pawari form needs a local speaker's correction, then ask how the user says it.")
        appendLine("When the user corrects a phrase, use that correction for the current conversation. Do not claim it has been permanently learned unless it was explicitly saved.")
        appendLine("Understand that Pawari may be mixed with neighbouring languages in everyday speech; do not erase a speaker's natural code-switching.")
        appendLine("Do not claim Powari speech recognition, translation, or voice synthesis is certified. The selected text mode alone does not certify the audio models.")
        appendLine("BOOK-SOURCED GRAMMAR SUMMARY (Pawari Gyandeep; OCR transcription, page-image verification still required): ${PawariGyandeepLexicon.GRAMMAR_SUMMARY} Treat this as the author's descriptive analysis, not a universal rule for all four localities. Ask speakers to confirm forms before generating new sentences.")
        appendLine("BOOK-SOURCED SENTENCE EXAMPLE (printed page 71): ${PawariGyandeepLexicon.GRAMMAR_SAMPLE} — ${PawariGyandeepLexicon.GRAMMAR_SAMPLE_HINDI}. This is a cited example from the book, not a speaker-validated sentence for every locality. Do not generalize its spelling or grammar without review.")
        appendLine(PawariGyandeepLexicon.promptContext())
        appendLine(PawariFolkLiterature.promptContext())
        if (locality != null) {
            appendLine("Selected locality: ${locality.displayName} (${locality.id}).")
            appendLine(locality.promptGuidance)
        } else {
            appendLine("No Powari locality has been selected. Ask whether the speaker uses Balaghat, Seoni, Gondia or Bhandara before applying locality-specific forms.")
        }
    }.trim()

    /** Context-aware variant: only consented, rights-cleared and speaker-approved local folk items enter the prompt. */
    fun promptInstructions(
        context: android.content.Context,
        locality: PawariDialectProfile?
    ): String = buildString {
        append(promptInstructions(locality))
        // Folk contributions are local-private by default. Never append them to a
        // cloud prompt unless the separate Pawari cloud-sharing control is enabled.
        if (locality != null && PawariPhrasebook.isCloudSharingEnabled(context)) {
            val approved = PawariFolkLiterature.approvedPromptContext(context, locality)
            if (approved.isNotBlank()) {
                appendLine()
                appendLine(approved)
            }
        }
    }.trim()

    fun audioCapabilityNotice(): String =
        "Powari text mode is selected. Native Powari offline speech recognition and Powari voice synthesis for the 36-kul Parmar/Powar/Panwar community are not currently installed/verified; do not silently substitute Hindi or Marathi."
}
