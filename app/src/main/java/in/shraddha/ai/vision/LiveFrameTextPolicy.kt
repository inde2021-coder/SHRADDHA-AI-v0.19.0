package `in`.shraddha.ai.vision

/**
 * Pure, JVM-testable policy for local OCR/object results. Kept separate from ML Kit
 * client construction so ordinary unit tests do not initialize Android services.
 */
internal const val MAX_LIVE_FRAME_TEXT_CHARS = 1400

internal data class LiveFrameObservation(
    val subtitles: String,
    val objects: List<String>,
    val trackingIds: List<Int>
) {
    fun toContext(): String = buildString {
        val safeSubtitles = sanitizeVisionText(subtitles, MAX_LIVE_FRAME_TEXT_CHARS)
        val safeObjects = objects.map { sanitizeVisionText(it, 80) }.filter { it.isNotBlank() }.take(20)
        if (safeSubtitles.isNotBlank()) append("Live subtitles/sign text: ").append(safeSubtitles).append(". ")
        if (safeObjects.isNotEmpty()) append("Visible tracked objects: ").append(safeObjects.joinToString()).append(". ")
        if (trackingIds.isNotEmpty()) append("Object tracking IDs: ").append(trackingIds.joinToString()).append(".")
    }.take(1800)
}

internal fun sanitizeVisionText(value: String, maxLength: Int): String =
    value.filterNot { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() && character !in charArrayOf('\n', '\r', '\t')) ||
            (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
    }.take(maxLength).trim()

/** Combine successful recognizer tasks without discarding usable results from other models. */
internal fun combineLiveFrameTaskResults(
    latinText: String?,
    devanagariText: String?,
    objects: List<String>?,
    trackingIds: List<Int>?,
    successfulTaskCount: Int,
    failure: Throwable? = null
): Result<LiveFrameObservation> {
    if (successfulTaskCount <= 0) {
        return Result.failure(failure ?: IllegalStateException("All on-device vision tasks failed."))
    }
    val combinedText = listOfNotNull(latinText, devanagariText)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString("\n")
        .let { sanitizeVisionText(it, MAX_LIVE_FRAME_TEXT_CHARS) }
    val safeObjects = objects.orEmpty()
        .map { sanitizeVisionText(it, 80) }
        .filter { it.isNotBlank() }
        .distinct()
        .take(20)
    val safeIds = trackingIds.orEmpty().distinct().take(20)
    return Result.success(LiveFrameObservation(combinedText, safeObjects, safeIds))
}
