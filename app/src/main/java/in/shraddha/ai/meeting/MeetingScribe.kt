package `in`.shraddha.ai.meeting

/**
 * Privacy-first transcript parser. It accepts text supplied by the user only.
 * It never opens a microphone, records calls, uploads content, or identifies attendees.
 */
data class MeetingTurn(val timestamp: String?, val speaker: String?, val text: String)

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
        """\b(action\s*item|todo|to-do|follow\s*up|we need to|i will|i'll|we will|let's|please)\b""",
        RegexOption.IGNORE_CASE
    )
    private val decisionPattern = Regex(
        """\b(decided|decision|agreed|approved|we will proceed|finalized)\b""",
        RegexOption.IGNORE_CASE
    )
    private val markerSpeakers = setOf("action", "action item", "todo", "to-do", "decision", "question", "summary")

    fun process(transcript: String): MeetingNotes {
        require(transcript.isNotBlank()) { "Transcript is empty" }
        require(transcript.length <= MAX_TRANSCRIPT_CHARS) { "Transcript exceeds the size limit" }
        val turns = transcript.lineSequence().mapNotNull(::parseTurn).toList()
        require(turns.isNotEmpty()) { "No readable transcript lines were found" }
        require(turns.size <= MAX_TURNS) { "Transcript contains too many lines" }
        val actionItems = turns.map { it.text.trim() }
            .filter { actionPattern.containsMatchIn(it) }.distinct().take(100)
        val decisions = turns.map { it.text.trim() }
            .filter { decisionPattern.containsMatchIn(it) }.distinct().take(100)
        val summary = turns.asSequence().map { it.text.trim() }
            .filter { it.length >= 20 }.distinct().take(3).joinToString(" ").take(1_000)
        return MeetingNotes(turns, summary, actionItems, decisions)
    }

    private fun parseTurn(line: String): MeetingTurn? {
        if (line.isBlank()) return null
        val match = turnPattern.matchEntire(line) ?: return MeetingTurn(null, null, line.trim())
        val timestamp = match.groupValues[1].ifBlank { null }
        val possibleSpeaker = match.groupValues[2].trim().ifBlank { null }
        val isMarker = possibleSpeaker?.lowercase() in markerSpeakers
        val speaker = if (isMarker) null else possibleSpeaker
        val text = if (isMarker) line.trim() else match.groupValues[3].trim()
        if (text.isBlank()) return null
        return MeetingTurn(timestamp, speaker, text)
    }
}
