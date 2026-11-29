package com.Lia.assistant.voice

/**
 * Bounded PCM segmenter for offline speech recognition.
 * Keeps a longer silence tail so natural pauses inside long Hindi/Sanskrit sentences
 * do not prematurely split the utterance. A hard 60-second ceiling matches the
 * recognizer's input guard and prevents unbounded memory growth.
 */
internal class OfflineSpeechSegmenter(
    private val maxSamples: Int = 16_000 * 60,
    private val silenceChunksToEnd: Int = 25,
    private val speechRmsThreshold: Float = 0.010f,
    private val minSpeechSamples: Int = 4_000
) {
    private val samples = ArrayList<Float>(minOf(maxSamples, 16_000 * 5))
    private var speechStarted = false
    private var silentChunks = 0

    init {
        require(maxSamples > 0)
        require(silenceChunksToEnd > 0)
        require(speechRmsThreshold >= 0f)
        require(minSpeechSamples in 1..maxSamples)
    }

    @Synchronized
    fun accept(pcm16: ByteArray, rms: Float): FloatArray? {
        if (pcm16.size < 2 || !rms.isFinite()) return null
        if (rms >= speechRmsThreshold) {
            if (!speechStarted) {
                samples.clear()
                speechStarted = true
            }
            silentChunks = 0
        } else if (speechStarted) {
            silentChunks++
        } else {
            // Do not retain ambient silence while waiting for the first speech frame.
            return null
        }

        var index = 0
        while (index + 1 < pcm16.size && samples.size < maxSamples) {
            val sample = ((pcm16[index + 1].toInt() shl 8) or (pcm16[index].toInt() and 0xff)).toShort()
            samples.add(sample / 32768.0f)
            index += 2
        }

        if (silentChunks >= silenceChunksToEnd || samples.size >= maxSamples) {
            val completed = if (samples.size >= minSpeechSamples) samples.toFloatArray() else null
            resetInternal()
            return completed
        }
        return null
    }

    @Synchronized
    fun reset() = resetInternal()

    @Synchronized
    internal fun bufferedSampleCount(): Int = samples.size

    private fun resetInternal() {
        for (index in samples.indices) samples[index] = 0f
        samples.clear()
        speechStarted = false
        silentChunks = 0
    }
}
