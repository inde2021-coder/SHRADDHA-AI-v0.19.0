package `in`.shraddha.ai.vision

import android.graphics.ImageFormat
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device live subtitle OCR and object tracking for camera JPEG frames.
 * No image bytes or OCR text are persisted by this processor.
 */
object LiveFrameIntelligence {
    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    private val detector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    private val inFlight = AtomicBoolean(false)

    fun analyzeJpeg(jpeg: ByteArray, onResult: (Result<LiveFrameObservation>) -> Unit) {
        if (jpeg.isEmpty() || jpeg.size > MAX_FRAME_BYTES) {
            runCatching { onResult(Result.failure(IllegalArgumentException("Live vision frame is empty or exceeds the 2.5 MB limit."))) }
            return
        }
        val runtime = Runtime.getRuntime()
        val pressure = RuntimePerformanceBudget.memoryPressure(runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory())
        if (!RuntimePerformanceBudget.allowLocalInference(pressure)) {
            runCatching { onResult(Result.failure(IllegalStateException("On-device vision paused briefly to protect available memory."))) }
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            runCatching { onResult(Result.failure(IllegalStateException("On-device vision is already processing a frame."))) }
            return
        }
        val frame = jpeg.copyOf()
        try {
            val image = InputImage.fromByteArray(frame, 0, frame.size, 0, ImageFormat.JPEG)
            val latinTask = latin.process(image)
            val devanagariTask = devanagari.process(image)
            val objectTask = detector.process(image)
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
                        val taskFailures = listOf(
                            "latin OCR" to latinTask,
                            "Devanagari OCR" to devanagariTask,
                            "object detection" to objectTask
                        ).filterNot { (_, task) -> task.isSuccessful }
                        val failure = if (taskFailures.isEmpty()) null else {
                            IllegalStateException(
                                "On-device vision tasks failed: " + taskFailures.joinToString("; ") { (name, task) ->
                                    val cause = task.exception
                                    "$name: ${cause?.javaClass?.simpleName ?: "unknown"}: ${cause?.message ?: "no error detail"}"
                                }
                            ).also { aggregate ->
                                taskFailures.mapNotNull { it.second.exception }.forEach(aggregate::addSuppressed)
                            }
                        }
                        combineLiveFrameTaskResults(
                            latinText = latinText,
                            devanagariText = devanagariText,
                            objects = objects,
                            trackingIds = ids,
                            successfulTaskCount = listOf(latinTask, devanagariTask, objectTask).count { it.isSuccessful },
                            failure = failure
                        )
                    } catch (error: Exception) {
                        Result.failure(error)
                    } finally {
                        frame.fill(0)
                        inFlight.set(false)
                    }
                    // A caller callback failure must never cause a second completion callback.
                    runCatching { onResult(result) }
                }
                .addOnFailureListener { error ->
                    frame.fill(0)
                    inFlight.set(false)
                    runCatching { onResult(Result.failure(error)) }
                }
        } catch (error: Exception) {
            frame.fill(0)
            inFlight.set(false)
            runCatching { onResult(Result.failure(error)) }
        }
    }

    fun close() {
        runCatching { latin.close() }
        runCatching { devanagari.close() }
        runCatching { detector.close() }
    }

    private const val MAX_FRAME_BYTES = 2_500_000
}
