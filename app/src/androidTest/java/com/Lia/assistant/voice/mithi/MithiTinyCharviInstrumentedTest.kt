package com.Lia.assistant.voice.mithi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class MithiTinyCharviInstrumentedTest {
    @Test
    fun downloadsAndSynthesizesHindiAndEnglishOnDevice() = runBlocking(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val progress = mutableListOf<String>()
        val installed = MithiTinyAssetManager.install(context) { progress += it }
        assertTrue(
            "Pinned Charvi model/G2P install failed: ${installed.exceptionOrNull()?.message}; progress=${progress.takeLast(8).joinToString()}",
            installed.isSuccess
        )

        val engine = MithiTinyCharviEngine(context)
        try {
            assertTrue("Mithi Tiny ONNX sessions did not initialize.", engine.initialize())
            val samplesByLanguage = listOf(
                Triple("hi", "नमस्ते! मैं श्रद्धा हूँ।", "mithi:hi:charvi"),
                Triple("en", "Hello! I am Shraddha.", "mithi:en:charvi")
            )
            for ((language, text, voice) in samplesByLanguage) {
                var sampleCount = 0L
                val sink = object : TtsAudioSink {
                    override fun onAudioAvailable(samples: FloatArray): Boolean {
                        assertTrue("Synthesis returned non-finite audio.", samples.all { it.isFinite() })
                        sampleCount += samples.size
                        return true
                    }
                    override fun isCancelled(): Boolean = false
                    override fun getSampleRate(): Int = engine.getSampleRate()
                }
                engine.synthesize(SynthesisRequest(text = text, voice = voice, language = language), sink)
                assertTrue("$language inference emitted no PCM samples.", sampleCount > 0L)
            }
        } finally {
            engine.release()
        }
    }
}
