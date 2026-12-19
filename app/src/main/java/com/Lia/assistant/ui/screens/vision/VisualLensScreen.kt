package com.Lia.assistant.ui.screens.vision

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.ContextCompat.startForegroundService
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.vision.LiveEyesCameraService
import `in`.shraddha.ai.future.OnlineAiConsent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private class BoundedWipingByteArrayOutputStream(private val maxBytes: Int) : ByteArrayOutputStream() {
    @Synchronized
    override fun write(value: Int) {
        check(count < maxBytes) { "Compressed image exceeds the safe size limit." }
        super.write(value)
    }

    @Synchronized
    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        check(length >= 0 && count <= maxBytes - length) {
            "Compressed image exceeds the safe size limit."
        }
        super.write(buffer, offset, length)
    }

    @Synchronized
    fun wipe() {
        buf.fill(0)
        reset()
    }
}

private fun safeVisualQuestion(value: String, maxLength: Int = 1_000): String =
    value.filterNot { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() && character !in charArrayOf('\n', '\r', '\t')) ||
            (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
    }.take(maxLength).trim()

private const val MAX_SOURCE_IMAGE_BYTES = 25L * 1024L * 1024L
private const val MAX_SOURCE_IMAGE_DIMENSION = 20_000
private const val MAX_SOURCE_IMAGE_PIXELS = 120_000_000L
private const val MAX_COMPRESSED_IMAGE_BYTES = 2_500_000

@Composable
fun VisualLensScreen(navController: NavController) {
    val context = LocalContext.current
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val previewHeight = (screenHeight * 0.32f).coerceIn(180.dp, 300.dp)
    val answerHeight = (screenHeight * 0.12f).coerceIn(72.dp, 120.dp)
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalNovaColors.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val cameraExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val screenDisposed = remember { AtomicBoolean(false) }
    val activeCaptureFile = remember { AtomicReference<File?>(null) }
    val assistantName = NovaPreferences.getString(
        context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
    ).trim().ifBlank { AssistantBrand.FULL_NAME }

    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("कैमरे को किसी वस्तु, जगह, लिखावट या समस्या की ओर करें और Shraddha से पूछें।") }
    var busy by remember { mutableStateOf(false) }
    var backgroundEyes by remember { mutableStateOf(LiveEyesCameraService.getState(context) == LiveEyesCameraService.STATE_ACTIVE) }
    var cloudAnalysisConsent by remember {
        mutableStateOf(context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(LiveEyesCameraService.PREF_CLOUD_ANALYSIS_ENABLED, false))
    }
    var liveTranslationConsent by remember {
        mutableStateOf(context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(LiveEyesCameraService.PREF_LIVE_TRANSLATION_ENABLED, false))
    }
    var liveTranslationText by remember { mutableStateOf("") }

    val controller = remember(context) {
        LifecycleCameraController(context).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            // LifecycleCameraController keeps preview enabled automatically; capture is
            // available through its default enabled use cases.
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraGranted = granted
        if (!granted) answer = "कैमरा अनुमति नहीं मिली। Android Settings में Shraddha AI के लिए Camera अनुमति दें।"
    }

    DisposableEffect(cameraGranted, backgroundEyes, lifecycleOwner, controller) {
        // Camera2 is exclusive on many devices: release the in-app preview before
        // the headless Live Eyes service opens the same physical camera.
        if (cameraGranted && !backgroundEyes) controller.bindToLifecycle(lifecycleOwner)
        else controller.unbind()
        onDispose { controller.unbind() }
    }
    DisposableEffect(cameraExecutor, screenDisposed, activeCaptureFile) {
        onDispose {
            screenDisposed.set(true)
            val pendingFile = activeCaptureFile.getAndSet(null)
            pendingFile?.delete()
            // Keep the callback executor alive until an in-flight CameraX callback
            // arrives; that callback performs a second file deletion and shuts it down.
            if (pendingFile == null) cameraExecutor.shutdown()
        }
    }
    LaunchedEffect(context) {
        while (true) {
            val (state, translation) = withContext(Dispatchers.IO) {
                LiveEyesCameraService.getState(context) to LiveEyesCameraService.getLatestTranslation(context)
            }
            backgroundEyes = state == LiveEyesCameraService.STATE_ACTIVE || state == LiveEyesCameraService.STATE_STARTING
            liveTranslationText = translation
            delay(700)
        }
    }

    fun captureAndAsk() {
        if (!cameraGranted) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        if (!OnlineAiConsent.isAllowed(context)) {
            answer = "Visual Lens AI analysis के लिए Settings > Connections में Allow Online AI चालू करें। बिना अनुमति तस्वीर backend पर नहीं भेजी जाएगी।"
            return
        }
        val prompt = safeVisualQuestion(question).ifBlank {
            "इस तस्वीर में क्या दिखाई दे रहा है? महत्वपूर्ण वस्तुएँ, लिखावट और उपयोगी जानकारी हिंदी में बताओ।"
        }
        val config = VoiceGatewaySettings.get(context)
        if (config.readError != null) {
            answer = "AI कनेक्शन सेटिंग पढ़ने में समस्या: " + config.readError
            return
        }
        if (!config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
            answer = "पहले Settings में सुरक्षित HTTPS AI backend URL और gateway token सेट करें।"
            return
        }
        if (busy || screenDisposed.get()) return
        busy = true
        answer = "कैमरा तस्वीर ले रहा है…"
        val file = File(context.cacheDir, "shraddha-visual-lens-${System.currentTimeMillis()}.jpg")
        activeCaptureFile.set(file)
        val output = ImageCapture.OutputFileOptions.Builder(file).build()
        try {
            controller.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                if (screenDisposed.get()) {
                    file.delete()
                    activeCaptureFile.compareAndSet(file, null)
                    cameraExecutor.shutdown()
                    return
                }
                var bitmap: Bitmap? = null
                var compressedForCleanup: ByteArray? = null
                try {
                    require(file.length() in 1..MAX_SOURCE_IMAGE_BYTES) {
                        "तस्वीर का आकार सुरक्षित सीमा से बड़ा है।"
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    require(bounds.outWidth in 1..MAX_SOURCE_IMAGE_DIMENSION &&
                        bounds.outHeight in 1..MAX_SOURCE_IMAGE_DIMENSION &&
                        bounds.outWidth.toLong() * bounds.outHeight.toLong() <= MAX_SOURCE_IMAGE_PIXELS
                    ) { "तस्वीर का resolution सुरक्षित सीमा से बड़ा है।" }
                    var sample = 1
                    while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
                        sample *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    val decodedBitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                        ?: throw IllegalStateException("तस्वीर पढ़ी नहीं जा सकी")
                    bitmap = decodedBitmap
                    val stream = BoundedWipingByteArrayOutputStream(MAX_COMPRESSED_IMAGE_BYTES)
                    val compressed = try {
                        check(decodedBitmap.compress(Bitmap.CompressFormat.JPEG, 78, stream)) {
                            "तस्वीर compress नहीं हो सकी।"
                        }
                        stream.toByteArray()
                    } finally {
                        stream.wipe()
                    }
                    compressedForCleanup = compressed
                    bitmap.recycle()
                    bitmap = null
                    val provider = NovaPreferences.getString(context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI")
                    if (screenDisposed.get()) {
                        compressed.fill(0)
                        compressedForCleanup = null
                        return
                    }
                    try {
                        DeviceLinkManager.analyzeScreen(
                            config.baseUrl, config.gatewayToken, provider, prompt, compressed, "general"
                        ) { result ->
                            if (!screenDisposed.get()) mainHandler.post {
                                answer = result.fold(
                                    onSuccess = { safeVisualQuestion(it, 4_000) },
                                    onFailure = { "AI से दृश्य समझने में समस्या: ${safeVisualQuestion(it.message.orEmpty()).take(240).ifBlank { "नेटवर्क या provider त्रुटि" }}" }
                                )
                                busy = false
                            }
                        }
                    } finally {
                        // analyzeScreen builds its request body synchronously; the source
                        // JPEG buffer is no longer needed once it has returned.
                        compressed.fill(0)
                        compressedForCleanup = null
                    }
                } catch (error: Exception) {
                    compressedForCleanup?.fill(0)
                    compressedForCleanup = null
                    bitmap?.recycle()
                    if (!screenDisposed.get()) mainHandler.post {
                        answer = "तस्वीर का विश्लेषण शुरू नहीं हो पाया: ${safeVisualQuestion(error.message.orEmpty()).take(240).ifBlank { "अनजान त्रुटि" }}"
                        busy = false
                    }
                } finally {
                    file.delete()
                    activeCaptureFile.compareAndSet(file, null)
                    if (screenDisposed.get()) cameraExecutor.shutdown()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                file.delete()
                activeCaptureFile.compareAndSet(file, null)
                if (!screenDisposed.get()) mainHandler.post {
                    answer = "कैमरा तस्वीर नहीं ले पाया: ${safeVisualQuestion(exception.message.orEmpty()).take(240).ifBlank { "कैमरा त्रुटि" }}"
                    busy = false
                }
                if (screenDisposed.get()) cameraExecutor.shutdown()
            }
            })
        } catch (error: Exception) {
            file.delete()
            activeCaptureFile.compareAndSet(file, null)
            if (!screenDisposed.get()) {
                answer = "कैमरा तस्वीर शुरू नहीं हो पाई: ${safeVisualQuestion(error.message.orEmpty()).take(240).ifBlank { "कैमरा त्रुटि" }}"
                busy = false
            } else {
                cameraExecutor.shutdown()
            }
        }
    }

    Column(
        Modifier.fillMaxSize().nightSky().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "SHRADDHA VISUAL LENS", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
        })

        Box(
            Modifier.fillMaxWidth().height(previewHeight)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF101522)),
            contentAlignment = Alignment.Center
        ) {
            if (cameraGranted) {
                AndroidView(
                    factory = { viewContext ->
                        PreviewView(viewContext).apply {
                            this.controller = controller
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        }
                    },
                    update = { it.controller = controller },
                    modifier = Modifier.fillMaxSize()
                )
                Text(
                    "LIVE CAMERA • AR NOT REQUIRED",
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopStart).padding(14.dp)
                        .clip(RoundedCornerShape(10.dp)).background(Color(0x99090D16)).padding(horizontal = 10.dp, vertical = 6.dp)
                )
                if (liveTranslationText.isNotBlank()) {
                    Text(
                        liveTranslationText,
                        color = Color.White,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(Color(0xDD090D16)).padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color(0xFFBDA4FF))
                    Text("Visual Lens को कैमरा अनुमति चाहिए", color = Color.White)
                    Text("यह सामान्य कैमरा + AI पर चलता है। ARCore जरूरी नहीं है।", color = Color(0xFFB8C0D0))
                }
            }
        }

        OutlinedTextField(
            value = question,
            onValueChange = { question = it.take(1_000) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            placeholder = { Text("पूछें: यह क्या है? इसे कैसे ठीक करूँ?") },
        )

        Text(
            answer,
            color = colors.textPrimary,
            modifier = Modifier.fillMaxWidth().heightIn(min = answerHeight, max = answerHeight)
                .clip(RoundedCornerShape(20.dp)).background(Color(0x661B2030)).padding(14.dp)
        )

        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Color(0x661B2030)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Live Eyes • Background", color = colors.textPrimary)
                Text("स्क्रीन बंद होने पर भी दृश्य जागरूकता; Android notification और camera indicator चालू रहेंगे।", color = colors.textSecondary)
                Text("आखिरी local observation encrypted रहती है, अधिकतम 60 सेकंड बाद expire होती है और Live Eyes बंद होने पर मिटा दी जाती है।", color = colors.textSecondary)
            }
            Switch(
                checked = backgroundEyes,
                onCheckedChange = { enabled ->
                    if (enabled && !cameraGranted) {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    } else if (enabled) {
                        // Local OCR/object tracking works without an internet connection.
                        // Cloud upload is separately controlled below.
                        controller.unbind()
                        backgroundEyes = true
                        runCatching {
                            startForegroundService(context, Intent(context, LiveEyesCameraService::class.java).setAction(LiveEyesCameraService.ACTION_START))
                        }.onFailure {
                            backgroundEyes = false
                            answer = "Live Eyes शुरू नहीं हो पाईं: " + (it.message ?: "अनजान त्रुटि")
                        }
                    } else {
                        backgroundEyes = false
                        runCatching {
                            context.startService(Intent(context, LiveEyesCameraService::class.java).setAction(LiveEyesCameraService.ACTION_STOP))
                        }.onFailure { answer = "Live Eyes बंद नहीं हो पाईं: " + (it.message ?: "अनजान त्रुटि") }
                    }
                }
            )
        }


        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Color(0x661B2030)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Cloud scene analysis • separate consent", color = colors.textPrimary)
                Text(
                    if (cloudAnalysisConsent) "Selected camera frames and fresh Live Eyes text observations may be sent to your configured HTTPS AI backend, including as context in chat while Live Eyes is active."
                    else "Off: camera OCR and object tracking stay on this device; no background frames are uploaded.",
                    color = colors.textSecondary
                )
            }
            Switch(
                checked = cloudAnalysisConsent,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        val config = VoiceGatewaySettings.get(context)
                        if (!OnlineAiConsent.isAllowed(context)) {
                            answer = "पहले Settings > Connections में Allow Online AI चालू करें।"
                        } else if (config.readError != null || !config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
                            answer = "Cloud analysis चालू करने से पहले सुरक्षित HTTPS AI backend सेट करें।"
                        } else {
                            cloudAnalysisConsent = true
                            context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean(LiveEyesCameraService.PREF_CLOUD_ANALYSIS_ENABLED, true).apply()
                            answer = "Cloud scene analysis की अनुमति चालू है। इसे कभी भी बंद कर सकते हैं।"
                            if (backgroundEyes) {
                                runCatching {
                                    startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                        .setAction(LiveEyesCameraService.ACTION_START))
                                }.onFailure { answer = "Cloud अनुमति सेव हुई, लेकिन Live Eyes restart नहीं हो पाईं: " + (it.message ?: "अनजान त्रुटि") }
                            }
                        }
                    } else {
                        cloudAnalysisConsent = false
                        context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(LiveEyesCameraService.PREF_CLOUD_ANALYSIS_ENABLED, false).apply()
                        answer = "Cloud analysis बंद है। Live Eyes केवल on-device OCR और object tracking करेंगी।"
                    }
                }
            )
        }

        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Color(0x661B2030)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Live translation overlay • Hindi", color = colors.textPrimary)
                Text(
                    if (liveTranslationConsent) "Live Eyes के कैमरा frames सुरक्षित HTTPS AI backend पर भेजकर हिंदी में अनुवाद करेगा। Settings > Connections में Allow Online AI भी चालू होना चाहिए। Source auto-detect है।"
                    else "Off: background camera frames का translation backend पर नहीं भेजा जाएगा।",
                    color = colors.textSecondary
                )
            }
            Switch(
                checked = liveTranslationConsent,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        val config = VoiceGatewaySettings.get(context)
                        if (!OnlineAiConsent.isAllowed(context)) {
                            answer = "पहले Settings > Connections में Allow Online AI चालू करें। Live camera frames तभी cloud पर भेजे जाएँगे।"
                        } else if (config.readError != null || !config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
                            answer = "Live translation चालू करने से पहले सुरक्षित HTTPS AI backend सेट करें।"
                        } else {
                            liveTranslationConsent = true
                            context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean(LiveEyesCameraService.PREF_LIVE_TRANSLATION_ENABLED, true).apply()
                            answer = "Live Hindi translation की अनुमति चालू है। इसे कभी भी बंद कर सकते हैं।"
                            if (backgroundEyes) {
                                runCatching {
                                    startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                        .setAction(LiveEyesCameraService.ACTION_START))
                                }.onFailure { answer = "अनुमति सेव हुई, लेकिन Live Eyes restart नहीं हो पाईं: " + (it.message ?: "अनजान त्रुटि") }
                            }
                        }
                    } else {
                        liveTranslationConsent = false
                        context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(LiveEyesCameraService.PREF_LIVE_TRANSLATION_ENABLED, false).apply()
                        answer = "Live translation बंद कर दिया गया है।"
                        if (backgroundEyes) {
                            runCatching {
                                startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                    .setAction(LiveEyesCameraService.ACTION_START))
                            }.onFailure { answer = "Live translation बंद हुआ, लेकिन service refresh नहीं हुई: " + (it.message ?: "अनजान त्रुटि") }
                        }
                    }
                }
            )
        }

        if (!cameraGranted) {
            androidx.compose.material3.Button(
                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("कैमरा अनुमति दें") }
        } else {
            androidx.compose.material3.Button(
                onClick = { captureAndAsk() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (busy) "विश्लेषण हो रहा है…" else "तस्वीर लेकर Shraddha से पूछें")
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
