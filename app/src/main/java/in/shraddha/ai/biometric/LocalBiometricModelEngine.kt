package `in`.shraddha.ai.biometric

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.min
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device ONNX inference for the checksum-verified downloaded models:
 * OpenCV SFace (data -> fc1), ECAPA-TDNN (waveform -> embedding), and
 * MiniFASNet-V2 passive PAD (input -> output).
 *
 * The engine never uploads biometric samples or embeddings. Review model licensing
 * and provenance before redistribution or deployment.
 */
class LocalBiometricModelEngine : Closeable {
    companion object {
        @Volatile private var activeInstances = 0
        internal fun hasActiveInstances(): Boolean = activeInstances > 0
        /** MiniFASNet V2: BGR NCHW float32 normalized to [0,1]. */
        internal fun preprocessMiniFasNetBgr(bgr80: ByteArray): FloatArray {
            require(bgr80.size == 80 * 80 * 3) { "Expected 80x80 BGR image." }
            val plane = 80 * 80
            val data = FloatArray(3 * plane)
            for (channel in 0..2) for (y in 0 until 80) for (x in 0 until 80) {
                val pixel = (y * 80 + x) * 3 + channel
                data[channel * plane + y * 80 + x] = (bgr80[pixel].toInt() and 0xff) / 255f
            }
            return data
        }

        /**
         * Crop the detected face with the model's 2.7x context margin, preserve BGR,
         * resize to 80x80, and return a short-lived byte buffer for passive PAD.
         */
        internal fun miniFasNetBgrCrop(bitmap: Bitmap, faceBounds: Rect): ByteArray {
            require(!bitmap.isRecycled && bitmap.width >= 2 && bitmap.height >= 2) {
                "A live, non-empty camera bitmap is required."
            }
            require(faceBounds.right > 0 && faceBounds.bottom > 0 &&
                faceBounds.left < bitmap.width && faceBounds.top < bitmap.height) {
                "Detected face box does not intersect the camera frame."
            }
            val faceWidth = faceBounds.width().toFloat()
            val faceHeight = faceBounds.height().toFloat()
            require(faceWidth >= 2f && faceHeight >= 2f) { "A valid detected face box is required." }
            val scale = min(
                2.7f,
                min((bitmap.width - 1f) / faceWidth, (bitmap.height - 1f) / faceHeight)
            )
            require(scale.isFinite() && scale > 0f) { "Face crop does not fit the camera frame." }

            val cropWidth = faceWidth * scale
            val cropHeight = faceHeight * scale
            var left = faceBounds.centerX() - cropWidth / 2f
            var top = faceBounds.centerY() - cropHeight / 2f
            var right = faceBounds.centerX() + cropWidth / 2f
            var bottom = faceBounds.centerY() + cropHeight / 2f

            if (left < 0f) {
                right -= left
                left = 0f
            }
            if (top < 0f) {
                bottom -= top
                top = 0f
            }
            if (right > bitmap.width - 1f) {
                left -= right - bitmap.width + 1f
                right = bitmap.width - 1f
            }
            if (bottom > bitmap.height - 1f) {
                top -= bottom - bitmap.height + 1f
                bottom = bitmap.height - 1f
            }

            val x1 = left.toInt().coerceIn(0, bitmap.width - 2)
            val y1 = top.toInt().coerceIn(0, bitmap.height - 2)
            val x2 = right.toInt().coerceIn(x1 + 1, bitmap.width - 1)
            val y2 = bottom.toInt().coerceIn(y1 + 1, bitmap.height - 1)
            val crop = Bitmap.createBitmap(bitmap, x1, y1, x2 - x1 + 1, y2 - y1 + 1)
            val resized = if (crop.width == 80 && crop.height == 80) crop
                else Bitmap.createScaledBitmap(crop, 80, 80, true)
            try {
                val bgr = ByteArray(80 * 80 * 3)
                var offset = 0
                for (row in 0 until 80) for (column in 0 until 80) {
                    val pixel = resized.getPixel(column, row)
                    bgr[offset++] = Color.blue(pixel).toByte()
                    bgr[offset++] = Color.green(pixel).toByte()
                    bgr[offset++] = Color.red(pixel).toByte()
                }
                return bgr
            } finally {
                if (resized !== crop && !resized.isRecycled) resized.recycle()
                if (!crop.isRecycled) crop.recycle()
            }
        }

        internal fun validMiniFasNetProbabilities(scores: FloatArray): Boolean =
            scores.size == 3 && scores.all { it.isFinite() && it in 0f..1f } &&
                abs(scores.sum() - 1f) <= 0.05f

        /** The ONNX graph returns logits; upstream applies softmax after model inference. */
        internal fun miniFasNetProbabilities(logits: FloatArray): FloatArray {
            require(logits.size == 3 && logits.all { it.isFinite() }) {
                "MiniFASNet must return three finite class logits."
            }
            val probabilities = softmax(logits)
            if (!validMiniFasNetProbabilities(probabilities)) {
                probabilities.fill(0f)
                throw IllegalArgumentException(
                    "MiniFASNet logits could not be converted to valid class probabilities."
                )
            }
            return probabilities
        }

        /** Upstream Minivision test.py identifies class index 1 as a real face. */
        internal fun isLiveFace(scores: FloatArray, minLiveScore: Float = 0.70f): Boolean {
            require(validMiniFasNetProbabilities(scores) && minLiveScore in 0f..1f) {
                "MiniFASNet must return three finite class probabilities that sum to one."
            }
            return scores[1] >= minLiveScore && scores[1] > scores[0] && scores[1] > scores[2]
        }

        internal fun softmax(scores: FloatArray): FloatArray {
            require(scores.isNotEmpty() && scores.all { it.isFinite() })
            val max = scores.maxOrNull() ?: return FloatArray(0)
            val exp = scores.map { kotlin.math.exp((it - max).toDouble()) }
            val sum = exp.sum()
            require(sum.isFinite() && sum > 0.0)
            return exp.map { (it / sum).toFloat() }.toFloatArray()
        }

        /** OpenCV FaceRecognizerSF feature() preprocessing for an already aligned RGB crop. */
        internal fun preprocessSFaceRgb(rgb112: ByteArray): FloatArray {
            require(rgb112.size == 112 * 112 * 3) { "Expected aligned 112x112 RGB image." }
            val data = FloatArray(3 * 112 * 112)
            var p = 0
            for (channel in 0..2) for (y in 0 until 112) for (x in 0 until 112) {
                val index = (y * 112 + x) * 3 + channel
                data[p++] = (rgb112[index].toInt() and 0xff).toFloat()
            }
            return data
        }
    }
    private val closed = AtomicBoolean(false)
    private val environment = OrtEnvironment.getEnvironment()
    init { synchronized(LocalBiometricModelEngine::class.java) { activeInstances++ } }
    private var faceSession: OrtSession? = null
    private var speakerSession: OrtSession? = null
    private var antiSpoofSession: OrtSession? = null
    @Volatile var faceModelLoadMs: Long = 0
        private set
    @Volatile var speakerModelLoadMs: Long = 0
        private set
    @Volatile var antiSpoofModelLoadMs: Long = 0
        private set
    @Volatile var lastFaceInferenceMs: Long = 0
        private set
    @Volatile var lastSpeakerInferenceMs: Long = 0
        private set
    @Volatile var lastAntiSpoofInferenceMs: Long = 0
        private set

    private fun createSession(modelPath: String): OrtSession {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        return try {
            environment.createSession(modelPath, options)
        } finally {
            options.close()
        }
    }

    @Synchronized
    fun loadFaceModel(modelPath: String) {
        val started = System.nanoTime()
        val candidate = createSession(modelPath)
        try {
            require(candidate.inputNames.contains("data")) { "Face model must expose input 'data'" }
            require(candidate.outputNames.contains("fc1")) { "Face model must expose output 'fc1'" }
            val inputShape = (candidate.inputInfo["data"]?.info as? TensorInfo)?.shape ?: error("Face model input 'data' must be a tensor")
            require(inputShape.size == 4 && (inputShape[0] == 1L || inputShape[0] == -1L) && inputShape[1] == 3L && inputShape[2] == 112L && inputShape[3] == 112L) { "Face model input shape must be [1|dynamic,3,112,112]" }
            val outputShape = (candidate.outputInfo["fc1"]?.info as? TensorInfo)?.shape ?: error("Face model output 'fc1' must be a tensor")
            require(outputShape.lastOrNull() == 128L) { "SFace model must output a 128-value embedding" }
            faceSession?.close()
            faceSession = candidate
            faceModelLoadMs = (System.nanoTime() - started) / 1_000_000L
        } catch (error: Exception) {
            candidate.close()
            throw error
        }
    }

    @Synchronized
    fun loadSpeakerModel(modelPath: String) {
        val started = System.nanoTime()
        val candidate = createSession(modelPath)
        try {
            require(candidate.inputNames.contains("waveform")) {
                "Speaker model must expose input 'waveform'"
            }
            require(candidate.outputNames.contains("embedding")) { "Speaker model must expose output 'embedding'" }
            val waveformShape = (candidate.inputInfo["waveform"]?.info as? TensorInfo)?.shape
                ?: error("Speaker model input 'waveform' must be a tensor")
            val embeddingShape = (candidate.outputInfo["embedding"]?.info as? TensorInfo)?.shape
                ?: error("Speaker model output 'embedding' must be a tensor")
            require(waveformShape.size == 2 && (waveformShape[0] == 1L || waveformShape[0] == -1L)) {
                "Speaker waveform input must be [1|dynamic,samples]"
            }
            // Exporters may encode the same vector as [192], [1,192], or another rank.
            // Validate the actual runtime tensor rather than assuming metadata rank.
            require(embeddingShape.isNotEmpty()) { "Speaker model output embedding has an empty shape" }
            val probeBuffer = nativeFloatBuffer(FloatArray(16_000))
            try {
                val probe = OnnxTensor.createTensor(environment, probeBuffer, longArrayOf(1, 16_000))
                probe.use { audio ->
                    val result = candidate.run(mapOf("waveform" to audio))
                    result.use {
                        val output = result.get("embedding").orElseThrow {
                            IllegalArgumentException("Speaker model output embedding is missing")
                        }
                        val values = flatten(output.value)
                        try {
                            require(values.size == 192) {
                                "Speaker model must produce 192 embedding values; " +
                                    "metadata shape=${embeddingShape.contentToString()}, " +
                                    "runtime shape=${(output.info as? TensorInfo)?.shape?.contentToString()}, " +
                                    "runtime values=${values.size}"
                            }
                        } finally { values.fill(0f) }
                    }
                }
            } finally { zero(probeBuffer) }
            speakerSession?.close()
            speakerSession = candidate
            speakerModelLoadMs = (System.nanoTime() - started) / 1_000_000L
        } catch (error: Exception) {
            candidate.close()
            throw error
        }
    }

    /**
     * SFace input contract: aligned RGB face, 112x112, channel-first, raw 0..255.
     * The caller must perform face detection and landmark alignment before calling.
     */
    @Synchronized
    fun faceEmbedding(alignedRgb112: ByteArray): FloatArray {
        require(alignedRgb112.size == 112 * 112 * 3) { "Expected an aligned 112x112 RGB face" }
        val session = faceSession ?: error("Face model is not loaded")
        // Camera input is interleaved RGB; the SFace ONNX graph consumes NCHW.
        val plane = 112 * 112
        val values = FloatArray(alignedRgb112.size)
        for (pixel in 0 until plane) {
            values[pixel] = (alignedRgb112[pixel * 3].toInt() and 0xff).toFloat()
            values[plane + pixel] = (alignedRgb112[pixel * 3 + 1].toInt() and 0xff).toFloat()
            values[2 * plane + pixel] = (alignedRgb112[pixel * 3 + 2].toInt() and 0xff).toFloat()
        }
        val started = System.nanoTime()
        val inputBuffer = nativeFloatBuffer(values)
        try {
            val tensor = OnnxTensor.createTensor(
                environment, inputBuffer, longArrayOf(1, 3, 112, 112)
            )
            tensor.use {
                val result = session.run(mapOf("data" to tensor))
                result.use {
                    val output = result.get("fc1").orElseThrow { IllegalStateException("Face model output fc1 missing") }
                    val rawEmbedding = flatten(output.value)
                    try {
                        return BiometricMath.unitNormalize(rawEmbedding)
                    } finally {
                        rawEmbedding.fill(0f)
                    }
                }
            }
        } finally {
            zero(inputBuffer)
            values.fill(0f)
            lastFaceInferenceMs = (System.nanoTime() - started) / 1_000_000L
        }
    }

    /** Load and validate the pinned MiniFASNet-V2 passive presentation-attack model. */
    @Synchronized
    fun loadAntiSpoofModel(modelPath: String) {
        val started = System.nanoTime()
        val candidate = createSession(modelPath)
        try {
            require(candidate.inputNames.contains("input")) { "MiniFASNet must expose input 'input'" }
            require(candidate.outputNames.contains("output")) { "MiniFASNet must expose output 'output'" }
            val inputShape = (candidate.inputInfo["input"]?.info as? TensorInfo)?.shape
                ?: error("MiniFASNet input must be a tensor")
            val outputShape = (candidate.outputInfo["output"]?.info as? TensorInfo)?.shape
                ?: error("MiniFASNet output must be a tensor")
            require(inputShape.size == 4 && (inputShape[0] == 1L || inputShape[0] == -1L) &&
                inputShape[1] == 3L && inputShape[2] == 80L && inputShape[3] == 80L) {
                "MiniFASNet input must be [1|dynamic,3,80,80]"
            }
            require(outputShape.size == 2 && (outputShape[0] == 1L || outputShape[0] == -1L) &&
                outputShape[1] == 3L) {
                "MiniFASNet output must be [1|dynamic,3] class logits"
            }

            val probeValues = FloatArray(3 * 80 * 80)
            val probeBuffer = nativeFloatBuffer(probeValues)
            try {
                val probe = OnnxTensor.createTensor(environment, probeBuffer, longArrayOf(1, 3, 80, 80))
                probe.use { tensor ->
                    val result = candidate.run(mapOf("input" to tensor))
                    result.use {
                        val output = result.get("output").orElseThrow {
                            IllegalArgumentException("MiniFASNet output is missing")
                        }
                        val logits = flatten(output.value)
                        try {
                            val probabilities = miniFasNetProbabilities(logits)
                            probabilities.fill(0f)
                        } finally {
                            logits.fill(0f)
                        }
                    }
                }
            } finally {
                zero(probeBuffer)
                probeValues.fill(0f)
            }

            antiSpoofSession?.close()
            antiSpoofSession = candidate
            antiSpoofModelLoadMs = (System.nanoTime() - started) / 1_000_000L
        } catch (error: Exception) {
            candidate.close()
            throw error
        }
    }

    /** Returns softmaxed [print, live, replay] probabilities for one 80x80 BGR crop. */
    @Synchronized
    fun antiSpoofScores(bgr80: ByteArray): FloatArray {
        val session = antiSpoofSession ?: error("Passive anti-spoof model is not loaded")
        require(bgr80.size == 80 * 80 * 3) { "Expected one 80x80 BGR face crop." }
        val started = System.nanoTime()
        val values = preprocessMiniFasNetBgr(bgr80)
        val inputBuffer = nativeFloatBuffer(values)
        try {
            val tensor = OnnxTensor.createTensor(environment, inputBuffer, longArrayOf(1, 3, 80, 80))
            tensor.use {
                val result = session.run(mapOf("input" to tensor))
                result.use {
                    val output = result.get("output").orElseThrow {
                        IllegalStateException("MiniFASNet output missing")
                    }
                    val logits = flatten(output.value)
                    try {
                        val probabilities = miniFasNetProbabilities(logits)
                        try {
                            return probabilities.copyOf()
                        } finally {
                            probabilities.fill(0f)
                        }
                    } finally {
                        logits.fill(0f)
                    }
                }
            }
        } finally {
            zero(inputBuffer)
            values.fill(0f)
            lastAntiSpoofInferenceMs = (System.nanoTime() - started) / 1_000_000L
        }
    }

    /**
     * ECAPA input contract: mono 16 kHz float32 PCM in [-1,1], at least 1 second.
     * Model graph includes its 80-band feature extraction and normalisation.
     */
    @Synchronized
    fun speakerEmbedding(monoPcm16k: FloatArray): FloatArray {
        require(monoPcm16k.size in 16_000..160_000) { "Record 1–10 seconds of 16 kHz audio" }
        require(monoPcm16k.all { it.isFinite() && it in -1.05f..1.05f }) { "Audio must be normalized 16 kHz PCM" }
        val session = speakerSession ?: error("Speaker model is not loaded")
        val started = System.nanoTime()
        val waveformBuffer = nativeFloatBuffer(monoPcm16k)
        try {
            val waveform = OnnxTensor.createTensor(
                environment, waveformBuffer, longArrayOf(1, monoPcm16k.size.toLong())
            )
            waveform.use { audio ->
                val result = session.run(mapOf("waveform" to audio))
                result.use {
                    val output = result.get("embedding").orElseThrow {
                        IllegalStateException("Speaker model output embedding missing")
                    }
                    val rawEmbedding = flatten(output.value)
                    try {
                        return BiometricMath.unitNormalize(rawEmbedding)
                    } finally {
                        rawEmbedding.fill(0f)
                    }
                }
            }
        } finally {
            zero(waveformBuffer)
            lastSpeakerInferenceMs = (System.nanoTime() - started) / 1_000_000L
        }
    }

    private fun nativeFloatBuffer(values: FloatArray): FloatBuffer = ByteBuffer
        .allocateDirect(values.size * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(values); rewind() }

    private fun zero(buffer: FloatBuffer) {
        buffer.clear()
        while (buffer.hasRemaining()) buffer.put(0f)
        buffer.clear()
    }

    private fun flatten(value: Any?): FloatArray = when (value) {
        is FloatArray -> value
        is Array<*> -> value.flatMap { flatten(it).asIterable() }.toFloatArray()
        else -> error("Unsupported ONNX output tensor type: ${value?.javaClass?.name}")
    }

    @Synchronized override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val failures = mutableListOf<Throwable>()
        faceSession?.let { session ->
            runCatching { session.close() }.onSuccess { faceSession = null }.onFailure { failures += it }
        }
        speakerSession?.let { session ->
            runCatching { session.close() }.onSuccess { speakerSession = null }.onFailure { failures += it }
        }
        antiSpoofSession?.let { session ->
            runCatching { session.close() }.onSuccess { antiSpoofSession = null }.onFailure { failures += it }
        }
        if (failures.isEmpty()) {
            synchronized(LocalBiometricModelEngine::class.java) {
                activeInstances = (activeInstances - 1).coerceAtLeast(0)
            }
        } else {
            // Keep the engine counted as live and permit another close attempt. Model
            // deletion remains blocked until every native ONNX session is actually closed.
            closed.set(false)
            throw IllegalStateException("One or more ONNX sessions could not be closed; model removal remains blocked.", failures.first())
        }
    }
}
