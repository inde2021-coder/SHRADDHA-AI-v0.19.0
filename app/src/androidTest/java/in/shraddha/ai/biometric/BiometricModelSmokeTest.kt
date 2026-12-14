package `in`.shraddha.ai.biometric

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BiometricModelSmokeTest {
    @Test
    fun selectedModelsDownloadVerifyAndRunOnDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val modelSpecs = BiometricModelInstaller.supportedModels().associateBy { it.kind }
        assertEquals(setOf("face", "speaker", "anti_spoof"), modelSpecs.keys)
        assertEquals(
            "c59760b0a30dd905e3757cbb9ddf5dde22f9a099dc3e74de77c263cbb202e67c",
            modelSpecs.getValue("speaker").sha256
        )
        assertTrue(modelSpecs.getValue("speaker").url.contains("/dd6e443/"))
        assertEquals(38_696_353L, modelSpecs.getValue("face").expectedBytes)
        assertEquals(
            "d7b3cd9ba8a7ceb13baa8c4720902e27ca3112eff52f926c08804af6b6eecc7b",
            modelSpecs.getValue("anti_spoof").sha256
        )
        val bundled = context.assets.list("biometric-models").orEmpty()
        assertFalse("Large ONNX models must not be bundled in the APK", bundled.any { it.endsWith(".onnx") })

        // Never delete or overwrite models belonging to the user's real app data.
        // The installer is pointed at an isolated test-only filesDir.
        val isolatedRoot = File(context.cacheDir, "biometric-model-smoke-${System.nanoTime()}")
        val isolatedContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(isolatedRoot, "files").apply { mkdirs() }
        }

        try {
            val directory = File(isolatedContext.filesDir, "biometric-models")
            val faceFile = File(directory, "sface.onnx")
            val speakerFile = File(directory, "ecapa-any-length.onnx")
            val antiSpoofFile = File(directory, "minifasnet-v2.onnx")

            BiometricModelInstaller.ensureInstalled(isolatedContext, "face")
            assertTrue("SFace model was not downloaded and verified", faceFile.isFile && faceFile.length() > 1_000_000L)
            assertFalse("Speaker model should remain on-demand until selected", speakerFile.exists())
            assertFalse("Passive PAD model should remain on-demand until face capture is selected", antiSpoofFile.exists())

            BiometricModelInstaller.ensureInstalled(isolatedContext, "speaker")
            assertTrue("ECAPA model was not downloaded and verified", speakerFile.isFile && speakerFile.length() > 1_000_000L)
            BiometricModelInstaller.ensureInstalled(isolatedContext, "anti_spoof")
            assertTrue("MiniFASNet model was not downloaded and verified", antiSpoofFile.isFile && antiSpoofFile.length() == 1_744_116L)

            val engine = LocalBiometricModelEngine()
            val syntheticRgb = ByteArray(112 * 112 * 3) { index ->
                ((index * 37 + index / 11) and 0xff).toByte()
            }
            val syntheticSpeech = FloatArray(48_000) { index ->
                (0.12 * sin(2.0 * PI * 220.0 * index / 16_000.0)).toFloat()
            }
            var cameraBitmap: Bitmap? = null
            var croppedBgr: ByteArray? = null
            var edgeCroppedBgr: ByteArray? = null
            var faceEmbedding: FloatArray? = null
            var speakerEmbedding: FloatArray? = null
            try {
                val testBitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).apply {
                    for (row in 0 until height) for (column in 0 until width) {
                        setPixel(column, row, Color.rgb(column % 256, row % 256, (column + row) % 256))
                    }
                }
                cameraBitmap = testBitmap
                val antiSpoofCrop = LocalBiometricModelEngine.miniFasNetBgrCrop(
                    testBitmap,
                    Rect(100, 55, 220, 185)
                )
                croppedBgr = antiSpoofCrop
                assertEquals(80 * 80 * 3, antiSpoofCrop.size)

                val edgeCrop = LocalBiometricModelEngine.miniFasNetBgrCrop(
                    testBitmap,
                    Rect(-10, 55, 110, 185)
                )
                edgeCroppedBgr = edgeCrop
                assertEquals(80 * 80 * 3, edgeCrop.size)

                engine.loadAntiSpoofModel(antiSpoofFile.absolutePath)
                val antiSpoofScores = engine.antiSpoofScores(antiSpoofCrop)
                try {
                    assertEquals(3, antiSpoofScores.size)
                    assertTrue(
                        "MiniFASNet probabilities are invalid",
                        LocalBiometricModelEngine.validMiniFasNetProbabilities(antiSpoofScores)
                    )
                    assertTrue("MiniFASNet inference timing was not recorded", engine.lastAntiSpoofInferenceMs > 0L)
                } finally {
                    antiSpoofScores.fill(0f)
                }

                engine.loadFaceModel(faceFile.absolutePath)
                val faceVector = engine.faceEmbedding(syntheticRgb)
                faceEmbedding = faceVector
                assertEquals(128, faceVector.size)
                assertUnitVector(faceVector)

                engine.loadSpeakerModel(speakerFile.absolutePath)
                val speakerVector = engine.speakerEmbedding(syntheticSpeech)
                speakerEmbedding = speakerVector
                assertEquals(192, speakerVector.size)
                assertUnitVector(speakerVector)
            } finally {
                syntheticRgb.fill(0)
                syntheticSpeech.fill(0f)
                croppedBgr?.fill(0)
                edgeCroppedBgr?.fill(0)
                faceEmbedding?.fill(0f)
                speakerEmbedding?.fill(0f)
                cameraBitmap?.let { if (!it.isRecycled) it.recycle() }
                engine.close()
            }
        } finally {
            isolatedRoot.deleteRecursively()
        }
    }

    private fun assertUnitVector(vector: FloatArray) {
        assertTrue("Embedding contains non-finite values", vector.all { it.isFinite() })
        val norm = kotlin.math.sqrt(vector.sumOf { it.toDouble() * it.toDouble() })
        assertTrue("Embedding is not normalized: $norm", kotlin.math.abs(norm - 1.0) < 0.001)
    }
}
