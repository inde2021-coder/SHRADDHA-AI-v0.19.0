package com.Lia.assistant.data

/**
 * Genre catalogue for the folk-literature chapter of Pawari Gyandeep.
 *
 * This intentionally stores genre metadata only. No song, proverb, riddle or
 * story text is copied from the copyrighted book. New entries must be supplied
 * by a contributor with documented consent and locality provenance.
 */
object PawariFolkLiterature {
    const val SOURCE_TITLE = "पवारी ज्ञानदीप — डॉ. ज्ञानेश्वर बापुजी टेंभरे"
    const val SOURCE_SECTION = "लोकसाहित्य अध्याय"
    const val SOURCE_URL = "https://archive.org/details/pawari-gyandeep-d-b-tembhare-5-7-22"

    enum class Genre(val displayName: String, val intakeHint: String) {
        WEDDING_SONG("विवाह गीत", "गीत का अवसर, गायक/गायिका की सहमति और स्थानीय बोली दर्ज करें।"),
        FOLK_SONG("लोकगीत", "गीत का प्रसंग, क्षेत्र और वक्ता/गायक की अनुमति दर्ज करें।"),
        PROSE("लोकगद्य / कथा", "कथा का शीर्षक, कथावाचक, क्षेत्र और साझा करने की अनुमति दर्ज करें।"),
        IDIOM("मुहावरे", "मुहावरे का अर्थ और वक्ता द्वारा दिया गया उदाहरण-वाक्य दर्ज करें।"),
        PROVERB("कहावतें", "कहावत का अर्थ, प्रयोग का प्रसंग और वक्ता की पुष्टि दर्ज करें।"),
        RIDDLE("पहेलियाँ", "पहेली, उसका उत्तर और स्थानीय वक्ता की पुष्टि दर्ज करें।")
    }

    enum class ReviewState(val label: String) {
        SOURCE_HEADING_ONLY("पुस्तक में विधा का उल्लेख; मूल सामग्री अभी जोड़ी नहीं गई"),
        CONTRIBUTOR_SUPPLIED("योगदानकर्ता से प्राप्त; समीक्षा बाकी"),
        SPEAKER_CONFIRMED("स्थानीय वक्ता से पुष्टि"),
        RIGHTS_CLEARED("उपयोग-अधिकार लिखित रूप में स्पष्ट"),
        APPROVED_FOR_APP("स्थानीय पुष्टि और उपयोग-अधिकार दोनों पूरे")
    }

    data class IntakeRecord(
        val genre: Genre,
        val localityId: String,
        val originalText: String,
        val HindiMeaningOrAnswer: String = "",
        val contributorNote: String = "",
        val consentRecorded: Boolean = false,
        val rightsCleared: Boolean = false,
        val reviewState: ReviewState = ReviewState.CONTRIBUTOR_SUPPLIED
    )

    val catalogue: List<Genre> = Genre.values().toList()

    /** Both speaker review and explicit rights/consent are required before app use. */
    fun isEligibleForApp(record: IntakeRecord): Boolean =
        record.consentRecorded &&
            record.rightsCleared &&
            record.reviewState == ReviewState.APPROVED_FOR_APP

    /** Metadata-only context; never invent or reconstruct missing folk texts. */
    fun promptContext(): String = buildString {
        appendLine("PAWARI FOLK-LITERATURE SOURCE CATALOGUE (metadata only; no folk texts imported):")
        appendLine("Source: $SOURCE_TITLE, $SOURCE_SECTION. Listed genres:")
        catalogue.forEach { appendLine("- ${it.displayName}: ${it.intakeHint}") }
        appendLine("Do not invent or attribute songs, stories, idioms, proverbs or riddles to this book. If a user supplies an item, preserve the exact original wording and ask for locality and speaker confirmation when missing. Keep Balaghat, Seoni, Gondia and Bhandara separate. Do not store, publish, train on or redistribute contributed material unless consent and rights are explicitly recorded. A contribution is not approved for app use until speaker review and rights clearance are both complete.")
    }
}
