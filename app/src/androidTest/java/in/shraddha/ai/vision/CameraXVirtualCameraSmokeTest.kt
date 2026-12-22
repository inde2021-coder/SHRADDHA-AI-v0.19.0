package `in`.shraddha.ai.vision

import android.Manifest
import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageCapture.OutputFileOptions
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the emulator's virtual back camera; no physical camera or user image is required. */
@RunWith(AndroidJUnit4::class)
class CameraXVirtualCameraSmokeTest {
    @Test
    fun virtualBackCameraBindsAndCapturesAFrame() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val hadCameraPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hadCameraPermission) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.CAMERA
            )
        }

        val owner = TestCameraLifecycleOwner()
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        val output = File(context.cacheDir, "camera-x-smoke-${System.nanoTime()}.jpg")
        val completed = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        var provider: ProcessCameraProvider? = null
        var ownerStarted = false

        try {
            val activeProvider = ProcessCameraProvider.getInstance(context).get(30, TimeUnit.SECONDS)
            provider = activeProvider
            val selector = CameraSelector.DEFAULT_BACK_CAMERA
            assertTrue("Android emulator virtual back camera is unavailable", activeProvider.hasCamera(selector))

            instrumentation.runOnMainSync {
                owner.start()
                ownerStarted = true
                activeProvider.bindToLifecycle(owner, selector, capture)
                capture.takePicture(
                    OutputFileOptions.Builder(output).build(),
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                            completed.countDown()
                        }

                        override fun onError(exception: ImageCaptureException) {
                            failure.set(exception)
                            completed.countDown()
                        }
                    }
                )
            }

            assertTrue("Virtual camera did not return a frame within 30 seconds", completed.await(30, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("CameraX virtual camera capture failed", it) }
            assertTrue("CameraX did not write a JPEG file", output.isFile)
            assertTrue("CameraX wrote an empty JPEG file", output.length() > 0L)
        } finally {
            runCatching {
                instrumentation.runOnMainSync {
                    provider?.let { activeProvider -> runCatching { activeProvider.unbindAll() } }
                    if (ownerStarted) runCatching { owner.stop() }
                }
            }
            // CameraX 1.4 exposes shutdownAsync specifically for test suites.
            // Wait for camera-service teardown before the instrumentation process exits.
            runCatching { provider?.shutdownAsync()?.get(10, TimeUnit.SECONDS) }
            output.delete()
            if (!hadCameraPermission) {
                runCatching {
                    instrumentation.uiAutomation.revokeRuntimePermission(
                        context.packageName,
                        Manifest.permission.CAMERA
                    )
                }
            }
        }
    }

    private class TestCameraLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle
            get() = registry

        fun start() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun stop() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}
