package `in`.shraddha.ai.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

internal fun sanitizeVisionText(value: String, maxLength: Int): String =
    value.filterNot { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() && character !in charArrayOf('\n', '\r', '\t')) ||
            (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
    }.take(maxLength).trim()

/**
 * On-device live subtitle OCR and object tracking for camera JPEG frames.
 * No image bytes or OCR text are persisted by this processor.
 */
object LiveFrameIntelligence {
    data class Observation(
        val subtitles: String,
        val objects: List<String>,
        val trackingIds: List<Int>
    ) {
        fun toContext(): String = buildString {
            val safeSubtitles = sanitizeVisionText(subtitles, MAX_TEXT_CHARS)
            val safeObjects = objects.map { sanitizeVisionText(it, 80) }.filter { it.isNotBlank() }.take(20)
            if (safeSubtitles.isNotBlank()) append("Live subtitles/sign text: ").append(safeSubtitles).append(". ")
            if (safeObjects.isNotEmpty()) append("Visible tracked objects: ").append(safeObjects.joinToString()).append(". ")
            if (trackingIds.isNotEmpty()) append("Object tracking IDs: ").append(trackingIds.joinToString()).append(".")
        }.take(1800)
    }

    /** Combine whichever on-device recognizers completed successfully; one model failure must not discard the others. */
    internal fun combineTaskResults(
        latinText: String?,
        devanagariText: String?,
        objects: List<String>?,
        trackingIds: List<Int>?,
        successfulTaskCount: Int,
        failure: Throwable? = null
    ): Result<Observation> {
        if (successfulTaskCount <= 0) {
            return Result.failure(failure ?: IllegalStateException("All on-device vision tasks failed."))
        }
        val combinedText = listOfNotNull(latinText, devanagariText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
            .let { sanitizeVisionText(it, MAX_TEXT_CHARS) }
        val safeObjects = objects.orEmpty()
            .map { sanitizeVisionText(it, 80) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(20)
        val safeIds = trackingIds.orEmpty().distinct().take(20)
        return Result.success(Observation(combinedText, safeObjects, safeIds))
    }

    // Defer Android/ML Kit client creation until camera analysis is actually requested.
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val devanagari by lazy { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }
    private val detector by lazy {
        ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                .enableMultipleObjects()
                .enableClassification()
                .build()
        )
    }
    private val inFlight = AtomicBoolean(false)

    fun analyzeJpeg(jpeg: ByteArray, onResult: (Result<Observation>) -> Unit) {
        if (jpeg.isEmpty() || jpeg.size > MAX_FRAME_BYTES) {
            runCatching { onResult(Result.failure(IllegalArgumentException("Live vision frame is empty or exceeds the 2.5 MB limit."))) }
            return
        }
        val runtime = Runtime.getRuntime()
        val usedMemoryBytes = runtime.totalMemory() - runtime.freeMemory()
        val maxMemoryBytes = runtime.maxMemory()
        val pressure = RuntimePerformanceBudget.memoryPressure(usedMemoryBytes, maxMemoryBytes)
        if (!RuntimePerformanceBudget.allowLocalInference(pressure)) {
            Log.w(TAG, "Local inference paused by memory budget: pressure=$pressure used=$usedMemoryBytes max=$maxMemoryBytes")
            runCatching { onResult(Result.failure(IllegalStateException("On-device vision paused briefly to protect available memory."))) }
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            Log.w(TAG, "Local inference rejected because another frame is still in flight.")
            runCatching { onResult(Result.failure(IllegalStateException("On-device vision is already processing a frame."))) }
            return
        }
        Log.i(TAG, "Starting local frame analysis: bytes=${jpeg.size}, memoryPressure=$pressure")
        val frame = jpeg.copyOf()
        var decodedBitmap: Bitmap? = null
        val pendingTasks = mutableListOf<Task<*>>()
        fun releaseFrame() {
            decodedBitmap?.let { bitmap -> if (!bitmap.isRecycled) bitmap.recycle() }
            decodedBitmap = null
            frame.fill(0)
            inFlight.set(false)
        }
        try {
            // ML Kit's byte-array overload accepts raw NV21/YV12 buffers, not JPEG bytes.
            // Decode the camera JPEG to a Bitmap and use the supported bitmap input path.
            val bitmap = BitmapFactory.decodeByteArray(frame, 0, frame.size)
                ?: error("Live vision frame is not a valid JPEG image.")
            decodedBitmap = bitmap
            require(bitmap.width > 0 && bitmap.height > 0) {
                "Live vision frame has invalid dimensions."
            }
            val image = InputImage.fromBitmap(bitmap, 0)
            val latinTask = latin.process(image).also { pendingTasks += it }
            val devanagariTask = devanagari.process(image).also { pendingTasks += it }
            val objectTask = detector.process(image).also { pendingTasks += it }
            Tasks.whenAllComplete(latinTask, devanagariTask, objectTask)
                .addOnSuccessListener {
                    val result = try {
                        val latinText = if (latinTask.isSuccessful) latinTask.result?.text else null
                        val devanagariText = if (devanagariTask.isSuccessful) devanagariTask.result?.text else null
                        val detectedObjects = if (objectTask.isSuccessful) objectTask.result.orEmpty() else emptyList()
                        val objects = detectedObjects.mapNotNull { item ->
                            val label = item.labels.maxByOrNull { it.confidence }?.text
                                ?: item.labels.firstOrNull()?.text
                            label?.let { sanitizeVisionText(it, 80) }?.takeIf { it.isNotBlank() }?.let { name ->
                                val id = item.trackingId
                                if (id == null) name else "$name#$id"
                            }
                        }.distinct().take(20)
                        val ids = detectedObjects.mapNotNull { it.trackingId }.distinct().take(20)
                        val taskFailures = listOf("latin-ocr" to latinTask, "devanagari-ocr" to devanagariTask, "object-detection" to objectTask)
                            .filterNot { it.second.isSuccessful }
                            .mapNotNull { (name, task) -> task.exception?.let { "$name: ${it.javaClass.name}: ${it.message}" to it } }
                        taskFailures.forEach { (description, error) -> Log.e(TAG, description, error) }
                        val failure = if (taskFailures.isEmpty()) null else IllegalStateException(
                            "On-device vision task failures: ${taskFailures.joinToString(" | ") { it.first }}",
                            taskFailures.first().second
                        )
                        combineTaskResults(
                            latinText = latinText,
                            devanagariText = devanagariText,
                            objects = objects,
                            trackingIds = ids,
                            successfulTaskCount = listOf(latinTask, devanagariTask, objectTask).count { it.isSuccessful },
                            failure = failure
                        )
                    } catch (error: Exception) {
                        Log.e(TAG, "Live vision task aggregation failed", error)
                        Result.failure(error)
                    } finally {
                        releaseFrame()
                    }
                    runCatching { onResult(result) }
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "Live vision task completion failed", error)
                    releaseFrame()
                    runCatching { onResult(Result.failure(error)) }
                }
        } catch (error: Exception) {
            Log.e(TAG, "Live vision frame processing could not start", error)
            val failureResult = Result.failure<Observation>(error)
            if (pendingTasks.isEmpty()) {
                releaseFrame()
                runCatching { onResult(failureResult) }
            } else {
                // A recognizer can throw while another task is already reading the bitmap.
                // Keep the frame alive until every task that did start has completed.
                Tasks.whenAllComplete(pendingTasks).addOnCompleteListener {
                    releaseFrame()
                    runCatching { onResult(failureResult) }
                }
            }
        }
    }

    fun close() {
        runCatching { latin.close() }
        runCatching { devanagari.close() }
        runCatching { detector.close() }
    }

    private const val TAG = "LiveFrameIntelligence"
    private const val MAX_FRAME_BYTES = 2_500_000
    private const val MAX_TEXT_CHARS = 1400
}
