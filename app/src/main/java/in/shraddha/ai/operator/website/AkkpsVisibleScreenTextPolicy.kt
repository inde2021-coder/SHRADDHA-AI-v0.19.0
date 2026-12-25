package `in`.shraddha.ai.operator.website

import java.text.Normalizer
import java.util.Locale

/** Unicode-safe normalization for matching local OCR text with visible DOM labels. */
object AkkpsVisibleScreenTextPolicy {
    fun normalizeLabel(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
}
