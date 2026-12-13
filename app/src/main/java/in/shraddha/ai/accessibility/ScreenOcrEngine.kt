package `in`.shraddha.ai.accessibility

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Pure bounds shared by OCR processing and its regression tests. */
internal object ScreenOcrPolicy {
    const val MAX_BITMAP_PIXELS = 12_000_000L
    const val MAX_LINES = 100
    const val MAX_LINE_CHARS = 120

    fun acceptsBitmap(width: Int, height: Int, recycled: Boolean): Boolean =
        !recycled && width > 0 && height > 0 && width.toLong() * height.toLong() <= MAX_BITMAP_PIXELS

    fun canAppendLine(currentCount: Int): Boolean = currentCount in 0 until MAX_LINES

    /** Both language recognizers must succeed; partial OCR can omit sensitive labels. */
    fun allRecognizersSucceeded(success: List<Boolean>): Boolean =
        success.size == 2 && success.all { it }

    // Short standalone numeric strings commonly contain OTPs or verification codes.
    // Redact them even when OCR sorts the value before its nearby label.
    private val shortVerificationCode = Regex("""(?<!\d)\d{5,8}(?!\d)""")

    fun containsSensitiveDigits(value: String): Boolean =
        SensitiveFieldDetector.containsPrivateIdentifier(value) ||
            shortVerificationCode.containsMatchIn(value)

    fun visibleText(value: String, sensitiveDigits: Boolean): String =
        if (sensitiveDigits) "संवेदनशील अंक छिपाए गए" else value.take(MAX_LINE_CHARS)
}

/** On-device OCR only. Text is redacted in memory and never uploaded or persisted. */
object ScreenOcrEngine {
    data class OcrLine(
        val text: String,
        val centerX: Float,
        val centerY: Float,
        val sensitive: Boolean = false
    )

    fun recognize(bitmap: Bitmap, done: (Result<List<OcrLine>>) -> Unit) {
        if (!ScreenOcrPolicy.acceptsBitmap(bitmap.width, bitmap.height, bitmap.isRecycled)) {
            done(Result.failure(IllegalArgumentException("OCR image invalid or too large; maximum is 12 megapixels.")))
            return
        }

        var latin: com.google.mlkit.vision.text.TextRecognizer? = null
        var devanagari: com.google.mlkit.vision.text.TextRecognizer? = null
        fun closeRecognizers() {
            runCatching { latin?.close() }
            runCatching { devanagari?.close() }
            latin = null
            devanagari = null
        }

        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            val latinTask = requireNotNull(latin).process(image)
            val devanagariTask = requireNotNull(devanagari).process(image)
            Tasks.whenAllComplete(latinTask, devanagariTask).addOnSuccessListener { tasks ->
                val result = runCatching {
                    if (!ScreenOcrPolicy.allRecognizersSucceeded(tasks.map { it.isSuccessful })) {
                        throw IllegalStateException("Both Latin and Devanagari OCR recognizers must complete successfully")
                    }
                    val lines = tasks.flatMap { task ->
                        (task.result as? Text)?.textBlocks.orEmpty()
                    }.flatMap { it.lines }
                        .sortedWith(compareBy({ it.boundingBox?.top ?: Int.MAX_VALUE }, { it.boundingBox?.left ?: Int.MAX_VALUE }))
                        .distinctBy { it.text.trim().lowercase(java.util.Locale.ROOT) }
                    val safe = mutableListOf<OcrLine>()
                    var hideFollowing = 0
                    for (line in lines) {
                        if (!ScreenOcrPolicy.canAppendLine(safe.size)) break
                        val value = line.text.trim()
                        if (value.isBlank()) continue
                        if (SensitiveFieldDetector.isSensitive(false, listOf(value))) {
                            hideFollowing = 2
                            continue
                        }
                        if (hideFollowing > 0) {
                            hideFollowing--
                            continue
                        }
                        val bounds = line.boundingBox ?: continue
                        val digitsSensitive = ScreenOcrPolicy.containsSensitiveDigits(value)
                        safe += OcrLine(
                            text = ScreenOcrPolicy.visibleText(value, digitsSensitive),
                            centerX = (bounds.exactCenterX() / bitmap.width).coerceIn(0f, 1f),
                            centerY = (bounds.exactCenterY() / bitmap.height).coerceIn(0f, 1f),
                            sensitive = digitsSensitive
                        )
                    }
                    if (safe.none { !it.sensitive }) {
                        throw IllegalStateException("No readable non-sensitive screen text was found")
                    }
                    safe.toList()
                }
                closeRecognizers()
                done(result)
            }.addOnFailureListener { error ->
                closeRecognizers()
                done(Result.failure(error))
            }
        } catch (error: Exception) {
            closeRecognizers()
            done(Result.failure(error))
        }
    }
}
