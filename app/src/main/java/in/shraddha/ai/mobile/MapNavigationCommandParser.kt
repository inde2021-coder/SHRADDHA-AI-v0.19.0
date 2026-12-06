package `in`.shraddha.ai.mobile

/** Parses only explicit map search/directions commands; never infers or reads device GPS. */
internal object MapNavigationCommandParser {
    enum class Mode { SEARCH, DIRECTIONS, CURRENT_LOCATION }
    data class Request(val mode: Mode, val destination: String = "")

    private val patterns = listOf(
        Regex("(?i)^\\s*(?:search maps for|search map for|find on maps|show on map)\\s+(.+?)\\s*$") to Mode.SEARCH,
        Regex("(?i)^\\s*(?:directions to|navigate to|take me to|route to)\\s+(.+?)\\s*$") to Mode.DIRECTIONS,
        Regex("^\\s*(?:मैप पर खोजो|मैप में खोजो|नक्शे पर खोजो)\\s+(.+?)\\s*$") to Mode.SEARCH,
        Regex("^\\s*(?:रास्ता बताओ|रास्ता दिखाओ|दिशा बताओ|मुझे ले चलो)\\s+(.+?)\\s*$") to Mode.DIRECTIONS
    )

    fun parse(command: String): Request? {
        if (command.length > 500 || command.any { it.isISOControl() }) return null
        val currentLocation = setOf(
            "where am i", "show my location", "my current location", "locate me",
            "मैं कहाँ हूँ", "मैं कहां हूं", "मेरी लोकेशन बताओ", "मेरा लोकेशन बताओ",
            "मेरा स्थान बताओ", "मेरी वर्तमान लोकेशन दिखाओ"
        )
        if (command.trim().lowercase() in currentLocation.map { it.lowercase() }) {
            return Request(Mode.CURRENT_LOCATION)
        }
        val match = patterns.firstNotNullOfOrNull { (pattern, mode) ->
            pattern.matchEntire(command)?.groupValues?.getOrNull(1)?.let { mode to it.trim() }
        } ?: return null
        val destination = match.second
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        if (destination.isBlank() || destination.length > 180 ||
            destination.contains("://") || destination.startsWith("www.", true) ||
            destination.any { it.isISOControl() }) return null
        return Request(match.first, destination)
    }
}
