package com.Lia.assistant.data

/**
 * Runtime contract for the Balaghat–Seoni Powari/Pawari language option.
 *
 * This is deliberately a language-support layer, not a fabricated dictionary or
 * acoustic model. Local expressions must come from speakers and stay tagged with
 * their locality. ASR/TTS capabilities are reported separately from text prompting.
 */
object PawariLanguagePack {
    const val LANGUAGE_ID = "pav" // Stable internal app identifier.
    const val ISO_639_3 = "pwr"
    const val DISPLAY_NAME = "पोवारी / Powari (बालाघाट–सिवनी)"
    const val SCRIPT_NAME = "देवनागरी"
    const val DATASET_ID = "pawari-balaghat-seoni-community"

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
        appendLine("LANGUAGE MODE: Pawari/Powari is selected as the response language, not as a decorative label.")
        appendLine("Write in the user's Powari variety first. Do not silently replace Pawari with standard Hindi, Marathi, or Hinglish.")
        appendLine("Use Devanagari unless the user asks for Roman transliteration; preserve the user's own spellings and forms.")
        appendLine("Balaghat and Seoni locality labels are separate data partitions. Never copy a phrase from another locality as if it were verified here.")
        appendLine("Use only speaker-confirmed expressions supplied in the current conversation or an explicitly shared, licensed, reviewed speaker phrasebook.")
        appendLine("Open Bible Stories (pwr) is a separately labelled reading resource under CC BY-SA 4.0, not an approved Balaghat–Seoni conversational corpus; its listed aliases include other varieties. Do not learn or imitate its forms as local Powari until speakers confirm them.")
        appendLine("The book पोवारी हाना is a proverb collection/source lead; do not reproduce its proverbs or use them for model training without permission from the rights holder.")
        appendLine("Historical 1904 Balaghat specimen candidates are research leads only; they are not verified modern Powari vocabulary and must never be treated as production training data without local speaker review.")
        appendLine("The in-app 60-word reference list comes from LanguageKnow / CLDF LSI v1.1 historical Grierson-derived forms and is marked awaiting native-speaker review. It is for lookup and community correction only; do not present a candidate as a verified modern Balaghat or Seoni translation.")
        appendLine("Open Bible Stories pwr includes 50 source audio recordings in its Door43 release; the public reading page currently exposes 48 translated story texts. These are listening/reference resources, not a validated local speech corpus or speaker-cloning permission.")
        appendLine("Use the community-preferred display name Powari (पोवारी); Pawari/Pawari Dictionary is a searchable source alias, not a reason to merge unrelated Pawri or Datia Pawari varieties.")
        appendLine("Do not invent vocabulary, conjugations, grammar rules, proverbs, or translations. If you cannot express a thought reliably, say briefly that the Pawari form needs a local speaker's correction, then ask how the user says it.")
        appendLine("When the user corrects a phrase, use that correction for the current conversation. Do not claim it has been permanently learned unless it was explicitly saved.")
        appendLine("Understand that Pawari may be mixed with neighbouring languages in everyday speech; do not erase a speaker's natural code-switching.")
        appendLine("Do not claim Pawari speech recognition, translation, or voice synthesis is certified. The selected text mode alone does not certify the audio models.")
        if (locality != null) {
            appendLine("Selected locality: ${locality.displayName} (${locality.id}).")
            appendLine(locality.promptGuidance)
        } else {
            appendLine("No Powari locality has been selected. Ask whether the speaker uses the Balaghat or Seoni variety before applying locality-specific forms.")
        }
    }.trim()

    fun audioCapabilityNotice(): String =
        "Powari text mode is selected. Native Pawari offline speech recognition and Pawari voice synthesis are not currently installed/verified; do not silently substitute Hindi or Marathi."
}
