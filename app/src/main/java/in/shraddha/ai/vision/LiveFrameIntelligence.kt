package `in`.shraddha.ai.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
        val decodedBitmap = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
        fun releaseDecodedBitmap() {
            decodedBitmap.getAndSet(null)?.let { bitmap ->
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
        try {
            // InputImage.fromByteArray accepts raw NV21/YV12 planes, not JPEG bytes.
            // Decode the JPEG first and keep the Bitmap alive until all ML Kit tasks finish.
            val bitmap = decodeJpegForMlKit(frame)
            decodedBitmap.set(bitmap)
            val image = InputImage.fromBitmap(bitmap, 0)
            // Some Play-services-backed ML Kit implementations can throw synchronously
            // while constructing a task (before returning a Task). Convert that failure
            // into a failed task so the other independent on-device models still run.
            val latinTask = try {
                latin.process(image)
            } catch (error: Exception) {
                Tasks.forException<com.google.mlkit.vision.text.Text>(error)
            }
            val devanagariTask = try {
                devanagari.process(image)
            } catch (error: Exception) {
                Tasks.forException<com.google.mlkit.vision.text.Text>(error)
            }
            val objectTask = try {
                detector.process(image)
            } catch (error: Exception) {
                Tasks.forException<List<com.google.mlkit.vision.objects.DetectedObject>>(error)
            }
            Tasks.whenAllComplete(latinTask, devanagariTask, objectTask)
                .addOnSuccessListener {
                    val result = try {
                        // Isolate each ML Kit task: one model's result-conversion failure must
                        // not discard valid OCR/object results produced by the other models.
                        val latinResult = runCatching {
                            if (!latinTask.isSuccessful) throw (latinTask.exception ?: IllegalStateException("Latin OCR task failed without a cause."))
                            latinTask.result?.text.orEmpty()
                        }
                        val devanagariResult = runCatching {
                            if (!devanagariTask.isSuccessful) throw (devanagariTask.exception ?: IllegalStateException("Devanagari OCR task failed without a cause."))
                            devanagariTask.result?.text.orEmpty()
                        }
                        val objectResult = runCatching {
                            if (!objectTask.isSuccessful) throw (objectTask.exception ?: IllegalStateException("Object detection task failed without a cause."))
                            objectTask.result.orEmpty().mapNotNull { item ->
                                val label = item.labels.orEmpty()
                                    .maxByOrNull { it.confidence }?.text
                                    ?: item.labels.orEmpty().firstOrNull()?.text
                                label?.let { sanitizeVisionText(it, 80) }?.takeIf { it.isNotBlank() }?.let { name ->
                                    val id = item.trackingId
                                    if (id == null) name else "$name#$id"
                                }
                            }.distinct().take(20) to objectTask.result.orEmpty().mapNotNull { it.trackingId }.distinct().take(20)
                        }
                        val failures = listOf(
                            "Latin OCR" to latinResult.exceptionOrNull(),
                            "Devanagari OCR" to devanagariResult.exceptionOrNull(),
                            "Object detection" to objectResult.exceptionOrNull()
                        ).filter { it.second != null }
                        val aggregateFailure = failures.takeIf { it.isNotEmpty() }?.let { taskFailures ->
                            IllegalStateException(
                                "On-device vision task failures: " + taskFailures.joinToString("; ") { (name, cause) ->
                                    "$name: ${cause!!::class.java.simpleName}: $cause"
                                }
                            ).also { aggregate ->
                                taskFailures.mapNotNull { it.second }.forEach(aggregate::addSuppressed)
                            }
                        }
                        val detected = objectResult.getOrNull()
                        combineLiveFrameTaskResults(
                            latinText = latinResult.getOrNull(),
                            devanagariText = devanagariResult.getOrNull(),
                            objects = detected?.first.orEmpty(),
                            trackingIds = detected?.second.orEmpty(),
                            successfulTaskCount = listOf(latinResult, devanagariResult, objectResult).count { it.isSuccess },
                            failure = aggregateFailure
                        )
                    } catch (error: Exception) {
                        Result.failure(
                            IllegalStateException(
                                "ML Kit result processing failed (${error::class.java.name}): $error",
                                error
                            )
                        )
                    } finally {
                        releaseDecodedBitmap()
                        frame.fill(0)
                        inFlight.set(false)
                    }
                    // A caller callback failure must never cause a second completion callback.
                    runCatching { onResult(result) }
                }
                .addOnFailureListener { error ->
                    releaseDecodedBitmap()
                    frame.fill(0)
                    inFlight.set(false)
                    val diagnostic = IllegalStateException(
                        "ML Kit task aggregation failed (${error::class.java.name}): $error",
                        error
                    )
                    runCatching { onResult(Result.failure(diagnostic)) }
                }
        } catch (error: Exception) {
            releaseDecodedBitmap()
            frame.fill(0)
            inFlight.set(false)
            val diagnostic = IllegalStateException(
                "Live frame pipeline setup failed (${error::class.java.name}): $error",
                error
            )
            runCatching { onResult(Result.failure(diagnostic)) }
        }
    }

    private fun decodeJpegForMlKit(frame: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(frame, 0, frame.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) {
            "Live vision frame is not a decodable JPEG image."
        }
        var sampleSize = 1
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > MAX_INFERENCE_DIMENSION) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(frame, 0, frame.size, options)
            ?: throw IllegalArgumentException("Live vision JPEG could not be decoded for on-device inference.")
    }

    fun close() {
        runCatching { latin.close() }
        runCatching { devanagari.close() }
        runCatching { detector.close() }
    }

    private const val MAX_FRAME_BYTES = 2_500_000
    private const val MAX_INFERENCE_DIMENSION = 1_280
}
