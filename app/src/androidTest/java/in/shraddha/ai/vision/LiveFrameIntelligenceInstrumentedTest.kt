package `in`.shraddha.ai.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises local ML Kit OCR/object detection on a synthetic frame; no cloud request or user image. */
@RunWith(AndroidJUnit4::class)
class LiveFrameIntelligenceInstrumentedTest {
    @Test
    fun localVisionPipelineProcessesSyntheticFrameWithoutCloudServices() {
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 112f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("SHRADDHA AI", 72f, 220f, paint)
        canvas.drawText("LIVE EYES", 72f, 410f, paint)
        canvas.drawRect(860f, 180f, 1120f, 520f, paint)

        val output = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
        val jpeg = output.toByteArray()
        val completed = CountDownLatch(1)
        val resultRef = AtomicReference<Result<LiveFrameObservation>?>(null)

        try {
            LiveFrameIntelligence.analyzeJpeg(jpeg) { result ->
                resultRef.set(result)
                completed.countDown()
            }
            assertTrue("Local vision pipeline did not finish within 30 seconds", completed.await(30, TimeUnit.SECONDS))
            val result = resultRef.get()
            assertTrue("Local vision pipeline returned no result", result != null)
            assertTrue("On-device vision failed: ${result!!.exceptionOrNull()?.message ?: "unknown error"}", result.isSuccess)
            val observation = result.getOrThrow()
            assertTrue(
                "Synthetic frame OCR did not detect its visible marker",
                observation.subtitles.contains("SHRADDHA", ignoreCase = true) ||
                    observation.subtitles.contains("LIVE", ignoreCase = true)
            )
        } finally {
            jpeg.fill(0)
            output.reset()
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
