package com.Lia.assistant.voice

import org.junit.Assert.*
import org.junit.Test

class OfflineSpeechSegmenterTest {
    private fun pcm(samples: Int, value: Int = 8_000): ByteArray = ByteArray(samples * 2).also { bytes ->
        for (i in 0 until samples) {
            bytes[i * 2] = (value and 0xff).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
    }

    @Test fun ambientSilenceDoesNotAccumulateSamples() {
        val segmenter = OfflineSpeechSegmenter()
        repeat(200) { assertNull(segmenter.accept(pcm(320, 0), 0.0f)) }
        assertEquals(0, segmenter.bufferedSampleCount())
    }

    @Test fun naturalPausesDoNotCloseSentenceTooEarly() {
        val segmenter = OfflineSpeechSegmenter()
        assertNull(segmenter.accept(pcm(4_000), 0.1f))
        repeat(49) { assertNull(segmenter.accept(pcm(320, 0), 0.0f)) }
        assertEquals(4_000 + (49 * 320), segmenter.bufferedSampleCount())
        val completed = segmenter.accept(pcm(320, 0), 0.0f)
        assertNotNull(completed)
        assertEquals(4_000 + (50 * 320), completed!!.size)
    }

    @Test fun recognizesQuietSpeechAboveTheLoweredNoiseThreshold() {
        val segmenter = OfflineSpeechSegmenter()
        assertNull(segmenter.accept(pcm(4_000, 400), 0.0122f))
        repeat(49) { assertNull(segmenter.accept(pcm(320, 0), 0.0f)) }
        val completed = segmenter.accept(pcm(320, 0), 0.0f)
        assertNotNull(completed)
        assertEquals(4_000 + (25 * 320), completed!!.size)
    }
    @Test fun maximumDurationClipsAndClosesTheSegmentAtSixtySeconds() {
        val segmenter = OfflineSpeechSegmenter()
        val completed = segmenter.accept(pcm(16_000 * 60 + 10_000), 0.1f)
        assertNotNull(completed)
        assertEquals(16_000 * 60, completed!!.size)
        assertEquals(0, segmenter.bufferedSampleCount())
    }

    @Test fun shortNoiseSegmentIsDiscardedAfterSilence() {
        val segmenter = OfflineSpeechSegmenter(silenceChunksToEnd = 25, minSpeechSamples = 1_000)
        assertNull(segmenter.accept(pcm(100), 0.1f))
        repeat(25) { assertNull(segmenter.accept(pcm(20, 0), 0.0f)) }
        assertEquals(0, segmenter.bufferedSampleCount())
    }

    @Test fun resetDiscardsPartialSpeech() {
        val segmenter = OfflineSpeechSegmenter()
        segmenter.accept(pcm(2_000), 0.1f)
        assertTrue(segmenter.bufferedSampleCount() > 0)
        segmenter.reset()
        assertEquals(0, segmenter.bufferedSampleCount())
    }
}
