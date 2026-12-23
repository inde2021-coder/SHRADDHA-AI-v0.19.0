package `in`.shraddha.ai.meeting

/**
 * ULTRON-inspired Meeting Scribe transcript processor.
 *
 * Accepts only transcript text explicitly supplied by the caller. It does not start a
 * microphone, capture calls, record audio, upload content, or infer attendee identities.
 * Recording/transcription must be separately permission-gated by the host application.
 */
data class MeetingTurn(
    val timestamp: String?,
    val speaker: String?,
    val text: String
)

data class MeetingNotes(
    val turns: List<MeetingTurn>,
    val summaryPreview: String,
    val actionItems: List<String>,
    val decisions: List<String>
)

object MeetingScribe {
    private const val MAX_TRANSCRIPT_CHARS = 100_000
    private const val MAX_TURNS = 2_000
    private val turnPattern = Regex("""^\s*(?:\[(\d{1,2}:\d{2}(?::\d{2})?)\]\s*)?(?:([^:\n]{1,60}):\s*)?(.+?)\s*$""")
    private val actionPattern = Regex(
        """(?:\b(?:action\s*(?:item)?|todo|to-do|follow\s*up)\s*:\s*|\b(?:we need to|i will|i'll|we will|let's|please)\b|कार्य\s*:\s*|काम\s*:\s*|करना\s*है|जिम्मेदारी\s*है|अगली\s*कार्रवाई)""",
        RegexOption.IGNORE_CASE
    )
    private val decisionPattern = Regex(
        """(?:\b(decided|decision|agreed|approved|we will proceed|finalized)\b|निर्णय\s*:\s*|तय\s*किया|सहमति\s*हुई|मंज़ूर\s*किया|मंजूर\s*किया)""",
        RegexOption.IGNORE_CASE
    )

    fun process(transcript: String): MeetingNotes {
        require(transcript.isNotBlank()) { "Transcript is empty" }
        require(transcript.length <= MAX_TRANSCRIPT_CHARS) { "Transcript exceeds the size limit" }

        val turns = transcript.lineSequence()
            .mapNotNull(::parseTurn)
            .toList()
        require(turns.isNotEmpty()) { "No readable transcript lines were found" }
        require(turns.size <= MAX_TURNS) { "Transcript contains too many lines" }

        val actionItems = turns.map { it.text.trim() }
            .filter { actionPattern.containsMatchIn(it) }
            .distinct()
            .take(100)
        val decisions = turns.map { it.text.trim() }
            .filter { decisionPattern.containsMatchIn(it) }
            .distinct()
            .take(100)
        val summary = turns.asSequence()
            .map { it.text.trim() }
            .filter { it.length >= 20 }
            .distinct()
            .take(3)
            .joinToString(" ")
            .take(1_000)

        return MeetingNotes(
            turns = turns,
            summaryPreview = summary,
            actionItems = actionItems,
            decisions = decisions
        )
    }

    private fun parseTurn(line: String): MeetingTurn? {
        if (line.isBlank()) return null
        val match = turnPattern.matchEntire(line) ?: return MeetingTurn(null, null, line.trim())
        val timestamp = match.groupValues[1].ifBlank { null }
        val possibleSpeaker = match.groupValues[2].trim().ifBlank { null }
        val text = match.groupValues[3].trim()
        if (text.isBlank()) return null

        // ACTION:/DECISION:/QUESTION: are transcript markers, not attendee names.
        // Preserve them in the text so the extraction rules can recognize them.
        val marker = possibleSpeaker?.uppercase()?.replace(' ', '_')
        val isMarker = timestamp == null && marker in setOf(
            "ACTION", "ACTION_ITEM", "TODO", "DECISION", "QUESTION"
        )
        val isHindiMarker = timestamp == null && possibleSpeaker in setOf("कार्य", "निर्णय", "प्रश्न")
        return if (isMarker || isHindiMarker) {
            MeetingTurn(null, null, "$possibleSpeaker: $text")
        } else {
            MeetingTurn(timestamp, possibleSpeaker, text)
        }
    }
}
