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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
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
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.vision.LiveEyesCameraService
import `in`.shraddha.ai.future.OnlineAiConsent
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun VisualLensScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalNovaColors.current
    val previewHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.28f).coerceIn(160.dp, 240.dp)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val cameraExecutor: ExecutorService = remember { Executors.newSingleThreadExecutor() }
    val assistantName = NovaPreferences.getString(
        context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME
    ).trim().ifBlank { AssistantBrand.FULL_NAME }

    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf(if (isEnglishUi) "Point the camera at an object, place, text or problem and ask Shraddha." else "कैमरे को किसी वस्तु, जगह, लिखावट या समस्या की ओर करें और Shraddha से पूछें।") }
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
        if (!granted) answer = if (isEnglishUi) "Camera permission was not granted. Allow Camera for Shraddha AI in Android Settings." else "कैमरा अनुमति नहीं मिली। Android Settings में Shraddha AI के लिए Camera अनुमति दें।"
    }

    DisposableEffect(cameraGranted, backgroundEyes, lifecycleOwner, controller) {
        // Camera2 is exclusive on many devices: release the in-app preview before
        // the headless Live Eyes service opens the same physical camera.
        if (cameraGranted && !backgroundEyes) controller.bindToLifecycle(lifecycleOwner)
        else controller.unbind()
        onDispose { controller.unbind() }
    }
    DisposableEffect(cameraExecutor) {
        onDispose { cameraExecutor.shutdown() }
    }
    LaunchedEffect(context) {
        while (true) {
            val state = LiveEyesCameraService.getState(context)
            backgroundEyes = state == LiveEyesCameraService.STATE_ACTIVE || state == LiveEyesCameraService.STATE_STARTING
            liveTranslationText = LiveEyesCameraService.getLatestTranslation(context)
            delay(700)
        }
    }

    fun captureAndAsk() {
        if (!cameraGranted) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        val prompt = question.trim().ifBlank { if (isEnglishUi) "What is visible in this picture? Describe important objects, text and useful details in English." else "इस तस्वीर में क्या दिखाई दे रहा है? महत्वपूर्ण वस्तुएँ, लिखावट और उपयोगी जानकारी हिंदी में बताओ।" }
        val config = VoiceGatewaySettings.get(context)
        if (config.readError != null) {
            answer = (if (isEnglishUi) "Could not read AI connection settings: " else "AI कनेक्शन सेटिंग पढ़ने में समस्या: ") + config.readError
            return
        }
        if (!config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
            answer = if (isEnglishUi) "First configure the secure HTTPS AI backend URL and gateway token in Settings." else "पहले Settings में सुरक्षित HTTPS AI backend URL और gateway token सेट करें।"
            return
        }
        if (busy) return
        busy = true
        answer = if (isEnglishUi) "Capturing camera image…" else "कैमरा तस्वीर ले रहा है…"
        val file = File(context.cacheDir, "shraddha-visual-lens-${System.currentTimeMillis()}.jpg")
        val output = ImageCapture.OutputFileOptions.Builder(file).build()
        controller.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                var sourceBytes: ByteArray? = null
                var bitmap: Bitmap? = null
                try {
                    sourceBytes = file.readBytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, bounds)
                    val sample = maxOf(1, maxOf(bounds.outWidth / 1280, bounds.outHeight / 1280))
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    bitmap = BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.size, options)
                        ?: throw IllegalStateException(if (isEnglishUi) "The image could not be read." else "तस्वीर पढ़ी नहीं जा सकी")
                    val compressed = ByteArrayOutputStream().use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 78, stream)
                        stream.toByteArray()
                    }
                    bitmap.recycle()
                    bitmap = null
                    sourceBytes.fill(0)
                    sourceBytes = null
                    if (compressed.size > 2_500_000) {
                        compressed.fill(0)
                        throw IllegalStateException(if (isEnglishUi) "The image exceeds the safe size limit." else "तस्वीर का आकार सुरक्षित सीमा से बड़ा है।")
                    }
                    val provider = NovaPreferences.getString(context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI")
                    DeviceLinkManager.analyzeScreen(
                        config.baseUrl, config.gatewayToken, provider, prompt, compressed, "general"
                    ) { result ->
                        compressed.fill(0)
                        mainHandler.post {
                            answer = result.fold(
                                onSuccess = { it },
                                onFailure = { if (isEnglishUi) "Could not analyze the scene with AI: ${it.message ?: "Network or provider error"}" else "AI से दृश्य समझने में समस्या: ${it.message ?: "नेटवर्क या provider त्रुटि"}" }
                            )
                            busy = false
                        }
                    }
                } catch (error: Exception) {
                    sourceBytes?.fill(0)
                    bitmap?.recycle()
                    mainHandler.post {
                        answer = if (isEnglishUi) "Could not start image analysis: ${error.message ?: "Unknown error"}" else "तस्वीर का विश्लेषण शुरू नहीं हो पाया: ${error.message ?: "अनजान त्रुटि"}"
                        busy = false
                    }
                } finally {
                    file.delete()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                file.delete()
                mainHandler.post {
                    answer = if (isEnglishUi) "Camera could not capture the image: ${exception.message ?: "Camera error"}" else "कैमरा तस्वीर नहीं ले पाया: ${exception.message ?: "कैमरा त्रुटि"}"
                    busy = false
                }
            }
        })
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = if (isEnglishUi) "Shraddha Visual Lens" else "श्रद्धा विज़ुअल लेंस", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })

        Box(
            Modifier.fillMaxWidth().height(previewHeight)
                .clip(RoundedCornerShape(26.dp))
                .background(colors.background),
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
                    if (isEnglishUi) "Live camera • ARCore not required" else "लाइव कैमरा • ARCore आवश्यक नहीं",
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.TopStart).padding(14.dp)
                        .clip(RoundedCornerShape(10.dp)).background(colors.surface.copy(alpha = 0.92f)).padding(horizontal = 10.dp, vertical = 6.dp)
                )
                if (liveTranslationText.isNotBlank()) {
                    Text(
                        liveTranslationText,
                        color = colors.textPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(colors.surface.copy(alpha = 0.94f)).padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = colors.accent)
                    Text(if (isEnglishUi) "Visual Lens needs camera permission" else "विज़ुअल लेंस को कैमरे की अनुमति चाहिए", color = colors.textPrimary)
                    Text(if (isEnglishUi) "This uses the standard camera + AI. ARCore is not required." else "यह सामान्य कैमरा + AI पर चलता है। ARCore जरूरी नहीं है।", color = colors.textSecondary)
                }
            }
        }

        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            placeholder = { Text(if (isEnglishUi) "Ask: What is this? How can I fix it?" else "पूछें: यह क्या है? इसे कैसे ठीक करूँ?") },
        )

        Text(
            answer,
            color = colors.textPrimary,
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp, max = 140.dp)
                .verticalScroll(rememberScrollState())
                .clip(RoundedCornerShape(20.dp)).background(colors.surfaceGlass.copy(alpha = 0.88f)).padding(14.dp)
        )

        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceGlass.copy(alpha = 0.88f)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (isEnglishUi) "Live Eyes • background camera" else "लाइव आइज़ • बैकग्राउंड कैमरा", color = colors.textPrimary)
                Text(if (isEnglishUi) "Visual recognition continues while the screen is off. The Android notification and camera indicator remain visible." else "स्क्रीन बंद होने पर भी दृश्य पहचान चालू रहेगी। Android की सूचना और कैमरा संकेतक दिखाई देते रहेंगे।", color = colors.textSecondary)
                Text(if (isEnglishUi) "The latest local observation is encrypted, expires after 60 seconds and is deleted when Live Eyes is stopped." else "आखिरी स्थानीय अवलोकन एन्क्रिप्टेड रहता है, 60 सेकंड में समाप्त होता है और Live Eyes बंद करने पर मिट जाता है।", color = colors.textSecondary)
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
                            answer = (if (isEnglishUi) "Could not start Live Eyes: " else "Live Eyes शुरू नहीं हो पाईं: ") + (it.message ?: if (isEnglishUi) "Unknown error" else "अनजान त्रुटि")
                        }
                    } else {
                        backgroundEyes = false
                        runCatching {
                            context.startService(Intent(context, LiveEyesCameraService::class.java).setAction(LiveEyesCameraService.ACTION_STOP))
                        }.onFailure { answer = (if (isEnglishUi) "Could not stop Live Eyes: " else "Live Eyes बंद नहीं हो पाईं: ") + (it.message ?: if (isEnglishUi) "Unknown error" else "अनजान त्रुटि") }
                    }
                }
            )
        }


        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceGlass.copy(alpha = 0.88f)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (isEnglishUi) "Cloud scene analysis • separate consent" else "क्लाउड दृश्य विश्लेषण • अलग अनुमति", color = colors.textPrimary)
                Text(
                    if (cloudAnalysisConsent) { if (isEnglishUi) "Selected camera frames and new Live Eyes text observations may be sent to your configured HTTPS AI backend. While Live Eyes is active, they may also be included as chat context." else "चुने गए कैमरा फ़्रेम और Live Eyes के नए टेक्स्ट अवलोकन आपके कॉन्फ़िगर किए HTTPS AI बैकएंड पर भेजे जा सकते हैं। Live Eyes चालू रहने पर ये चैट के संदर्भ में भी शामिल हो सकते हैं।" } else { if (isEnglishUi) "Off: camera OCR and object tracking stay on this device; background frames are not uploaded." else "बंद: कैमरा OCR और ऑब्जेक्ट ट्रैकिंग इसी डिवाइस पर रहेंगी; बैकग्राउंड फ़्रेम अपलोड नहीं होंगे।" },
                    color = colors.textSecondary
                )
            }
            Switch(
                checked = cloudAnalysisConsent,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        val config = VoiceGatewaySettings.get(context)
                        if (config.readError != null || !config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
                            answer = if (isEnglishUi) "Configure the secure HTTPS AI backend before enabling cloud analysis." else "क्लाउड विश्लेषण चालू करने से पहले सुरक्षित HTTPS AI बैकएंड सेट करें।"
                        } else {
                            cloudAnalysisConsent = true
                            context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean(LiveEyesCameraService.PREF_CLOUD_ANALYSIS_ENABLED, true).apply()
                            answer = if (isEnglishUi) "Cloud scene analysis consent is on. You can turn it off at any time." else "क्लाउड दृश्य विश्लेषण की अनुमति चालू है। इसे कभी भी बंद कर सकते हैं।"
                            if (backgroundEyes) {
                                runCatching {
                                    startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                        .setAction(LiveEyesCameraService.ACTION_START))
                                }.onFailure { answer = (if (isEnglishUi) "Cloud consent was saved, but Live Eyes could not restart: " else "Cloud अनुमति सेव हुई, लेकिन Live Eyes restart नहीं हो पाईं: ") + (it.message ?: if (isEnglishUi) "Unknown error" else "अनजान त्रुटि") }
                            }
                        }
                    } else {
                        cloudAnalysisConsent = false
                        context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(LiveEyesCameraService.PREF_CLOUD_ANALYSIS_ENABLED, false).apply()
                        answer = if (isEnglishUi) "Cloud analysis is off. Live Eyes will perform OCR and object tracking only on this device." else "क्लाउड विश्लेषण बंद है। Live Eyes केवल इसी डिवाइस पर OCR और ऑब्जेक्ट ट्रैकिंग करेंगी।"
                    }
                }
            )
        }

        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceGlass.copy(alpha = 0.88f)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (isEnglishUi) "Live translation overlay • Hindi" else "लाइव अनुवाद ओवरले • हिंदी", color = colors.textPrimary)
                Text(
                    if (liveTranslationConsent) { if (isEnglishUi) "Live Eyes sends camera frames to the secure HTTPS AI backend for Hindi translation. Allow Online AI must also be enabled in Settings > Connections. The source language is detected automatically." else "Live Eyes के कैमरा फ़्रेम सुरक्षित HTTPS AI बैकएंड पर भेजकर हिंदी में अनुवाद करेगी। सेटिंग्स > कनेक्शन में ऑनलाइन AI की अनुमति भी चालू होनी चाहिए। स्रोत भाषा अपने-आप पहचानी जाएगी।" } else { if (isEnglishUi) "Off: background camera frames are not sent to the backend for translation." else "बंद: बैकग्राउंड कैमरा फ़्रेम अनुवाद के लिए बैकएंड पर नहीं भेजे जाएँगे।" },
                    color = colors.textSecondary
                )
            }
            Switch(
                checked = liveTranslationConsent,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        val config = VoiceGatewaySettings.get(context)
                        if (!OnlineAiConsent.isAllowed(context)) {
                            answer = if (isEnglishUi) "First enable Allow Online AI in Settings > Connections. Live camera frames will be sent to the cloud only then." else "पहले सेटिंग्स > कनेक्शन में ऑनलाइन AI की अनुमति चालू करें। लाइव कैमरा फ़्रेम तभी क्लाउड पर भेजे जाएँगे।"
                        } else if (config.readError != null || !config.baseUrl.startsWith("https://") || config.gatewayToken.isBlank()) {
                            answer = if (isEnglishUi) "Configure the secure HTTPS AI backend before enabling live translation." else "Live translation चालू करने से पहले सुरक्षित HTTPS AI backend सेट करें।"
                        } else {
                            liveTranslationConsent = true
                            context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean(LiveEyesCameraService.PREF_LIVE_TRANSLATION_ENABLED, true).apply()
                            answer = if (isEnglishUi) "Live Hindi translation consent is on. You can turn it off at any time." else "Live Hindi translation की अनुमति चालू है। इसे कभी भी बंद कर सकते हैं।"
                            if (backgroundEyes) {
                                runCatching {
                                    startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                        .setAction(LiveEyesCameraService.ACTION_START))
                                }.onFailure { answer = (if (isEnglishUi) "Consent was saved, but Live Eyes could not restart: " else "अनुमति सेव हुई, लेकिन Live Eyes restart नहीं हो पाईं: ") + (it.message ?: if (isEnglishUi) "Unknown error" else "अनजान त्रुटि") }
                            }
                        }
                    } else {
                        liveTranslationConsent = false
                        context.getSharedPreferences(LiveEyesCameraService.AMBIENT_PREFS, android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(LiveEyesCameraService.PREF_LIVE_TRANSLATION_ENABLED, false).apply()
                        answer = if (isEnglishUi) "Live translation is off." else "लाइव अनुवाद बंद कर दिया गया है।"
                        if (backgroundEyes) {
                            runCatching {
                                startForegroundService(context, Intent(context, LiveEyesCameraService::class.java)
                                    .setAction(LiveEyesCameraService.ACTION_START))
                            }.onFailure { answer = (if (isEnglishUi) "Live translation was stopped, but the service did not refresh: " else "Live translation बंद हुआ, लेकिन service refresh नहीं हुई: ") + (it.message ?: if (isEnglishUi) "Unknown error" else "अनजान त्रुटि") }
                        }
                    }
                }
            )
        }

        if (!cameraGranted) {
            NovaButton(
                text = if (isEnglishUi) "Grant camera permission" else "कैमरा अनुमति दें",
                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.PRIMARY
            )
        } else {
            NovaButton(
                text = if (isEnglishUi) { if (busy) "Analyzing…" else "Capture and ask Shraddha" } else { if (busy) "विश्लेषण हो रहा है…" else "तस्वीर लेकर श्रद्धा से पूछें" },
                onClick = { captureAndAsk() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.PRIMARY
            )
        }
        Spacer(Modifier.height(2.dp))
    }
}
