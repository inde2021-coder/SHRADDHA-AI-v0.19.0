package `in`.shraddha.ai.accessibility

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** On-device OCR only. Text is redacted in memory and never uploaded or persisted. */
object ScreenOcrEngine {
    data class OcrLine(
        val text: String,
        val centerX: Float,
        val centerY: Float,
        val sensitive: Boolean = false
    )

    private const val MAX_BITMAP_PIXELS = 12_000_000L
    private const val MAX_LINES = 100
    private const val MAX_LINE_CHARS = 120

    fun recognize(bitmap: Bitmap, done: (Result<List<OcrLine>>) -> Unit) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0 ||
            bitmap.width.toLong() * bitmap.height.toLong() > MAX_BITMAP_PIXELS
        ) {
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
                    val lines = tasks.flatMap { task ->
                        if (task.isSuccessful) (task.result as? Text)?.textBlocks.orEmpty() else emptyList()
                    }.flatMap { it.lines }
                        .sortedWith(compareBy({ it.boundingBox?.top ?: Int.MAX_VALUE }, { it.boundingBox?.left ?: Int.MAX_VALUE }))
                        .distinctBy { it.text.trim().lowercase(java.util.Locale.ROOT) }
                    val safe = mutableListOf<OcrLine>()
                    var hideFollowing = 0
                    for (line in lines) {
                        if (safe.size >= MAX_LINES) break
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
                        val digitsSensitive = SensitiveFieldDetector.containsPrivateIdentifier(value)
                        safe += OcrLine(
                            text = if (digitsSensitive) "संवेदनशील अंक छिपाए गए" else value.take(MAX_LINE_CHARS),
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
