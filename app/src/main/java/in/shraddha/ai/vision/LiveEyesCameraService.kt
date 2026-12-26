package `in`.shraddha.ai.vision

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.future.OnlineAiConsent
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * User-started, headless camera-as-eyes session. No preview surface is created.
 * Android's camera privacy indicator and foreground notification remain visible.
 */
class LiveEyesCameraService : Service() {
    @Volatile private var worker: HandlerThread? = null
    @Volatile private var camera: CameraDevice? = null
    @Volatile private var reader: ImageReader? = null
    private val sessionEpoch = AtomicLong(0L)
    @Volatile private var stopped = false
    @Volatile private var liveTranslationSession: LiveVisualTranslationSession? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopped = true
            sessionEpoch.incrementAndGet()
            liveTranslationSession?.stop()
            liveTranslationSession = null
            closeCamera()
            publishState(STATE_OFF)
            stopSelf()
            return START_NOT_STICKY
        }
        // A null, stale or unknown service intent must never turn on the camera.
        if (intent?.action != ACTION_START) {
            stopped = true
            sessionEpoch.incrementAndGet()
            closeCamera()
            publishState(STATE_OFF)
            stopSelf()
            return START_NOT_STICKY
        }
        // Android 14+ can reject a camera foreground-service start when CAMERA
        // permission is absent. Check before startForeground so revocation fails closed
        // without crashing the process or briefly advertising an active camera session.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            stopped = true
            sessionEpoch.incrementAndGet()
            closeCamera()
            publishState(STATE_OFF)
            stopSelf()
            return START_NOT_STICKY
        }
        stopped = false
        val epoch = sessionEpoch.incrementAndGet()
        publishState(STATE_STARTING)
        val assistantName = assistantName()
        startForeground(NOTIFICATION_ID, notification("$assistantName Eyes चालू हैं"))
        val cloudEnabled = getSharedPreferences(AMBIENT_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_CLOUD_ANALYSIS_ENABLED, false) && OnlineAiConsent.isAllowed(this)
        val config = VoiceGatewaySettings.get(this)
        val backendReady = config.readError == null && config.baseUrl.startsWith("https://") && config.gatewayToken.isNotBlank()
        // A missing cloud gateway must never disable the local-first camera path.
        // Cloud frames are independently gated below; local OCR/object tracking remains active.
        closeCamera()
        liveTranslationSession?.stop()
        liveTranslationSession = null
        val translationConsent = getSharedPreferences(AMBIENT_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_LIVE_TRANSLATION_ENABLED, false) && OnlineAiConsent.isAllowed(this)
        if (translationConsent && backendReady) {
            liveTranslationSession = LiveVisualTranslationSession(
                baseUrl = config.baseUrl,
                gatewayToken = config.gatewayToken,
                provider = visionProvider(),
                sourceLanguage = "auto",
                targetLanguage = "hi",
                onUpdate = { translated ->
                    if (!stopped && sessionEpoch.get() == epoch) {
                        val safeTranslation = sanitizeVisionText(translated, 1_200)
                        if (safeTranslation.isNotBlank()) runCatching {
                            EncryptedFeatureStore(applicationContext).apply {
                                put(PREF_TRANSLATION, safeTranslation).getOrThrow()
                                put(PREF_TRANSLATION_AT, System.currentTimeMillis().toString()).getOrThrow()
                            }
                            VoiceSessionManager.updateLiveVisualContext("Live camera translation: " + safeTranslation.take(1_000))
                        }.onFailure { error ->
                            android.util.Log.w("ShraddhaLiveTranslation", "Could not persist translation context", error)
                        }
                    }
                },
                audit = { event, detail ->
                    android.util.Log.i("ShraddhaLiveTranslation", "$event: $detail")
                }
            ).also { runCatching { it.start() }.onFailure {
                android.util.Log.w("ShraddhaLiveTranslation", "Could not start live translation", it)
                liveTranslationSession = null
            } }
        }
        updateNotification(
            when {
                cloudEnabled && backendReady && translationConsent -> "Live Eyes active • consented scene analysis + live translation"
                cloudEnabled && backendReady -> "Live Eyes active • local + consented cloud scene understanding"
                translationConsent && backendReady -> "Live Eyes active • consented live translation"
                cloudEnabled || translationConsent -> "Live Eyes active • local-only (secure cloud consent or backend unavailable)"
                else -> "Live Eyes active • on-device OCR and object tracking only"
            }
        )
        openHeadlessCamera(if (backendReady) config.baseUrl else "", if (backendReady) config.gatewayToken else "", epoch)
        return START_NOT_STICKY
    }

    private fun notification(message: String): Notification {
        val channelId = "shraddha_live_eyes"
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(channelId, "${assistantName()} Eyes", NotificationManager.IMPORTANCE_LOW))
        }
        val stopIntent = Intent(this, LiveEyesCameraService::class.java).setAction(ACTION_STOP)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val stopPendingIntent = PendingIntent.getService(this, 74, stopIntent, pendingFlags)
        return Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_camera).setContentTitle("${assistantName()} Eyes")
            .setContentText(message).setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopPendingIntent).build()
    }

    private fun assistantName(): String =
        NovaPreferences.getString(this, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.NAME)
            .trim().ifBlank { AssistantBrand.NAME }

    private fun visionProvider(): String {
        val selected = NovaPreferences.getString(this, NovaPreferences.Keys.AI_PROVIDER, "GEMINI")
            .trim().uppercase(Locale.ROOT)
        return when (selected) {
            "GEMINI" -> "gemini"
            "OPENAI" -> "openai"
            "CLAUDE", "ANTHROPIC" -> "anthropic"
            // Groq and Perplexity are not currently exposed by /api/vision.
            // Use the backend's configured automatic failover instead of silently misrouting.
            "AUTO", "GROQ", "PERPLEXITY" -> "auto"
            else -> "auto"
        }
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    private fun openHeadlessCamera(baseUrl: String, token: String, epoch: Long) {
        val cameraWorker = HandlerThread("ShraddhaLiveEyes").also { it.start() }
        worker = cameraWorker
        val handler = Handler(cameraWorker.looper)
        // Frame/request state belongs to this exact camera generation. A late callback
        // from a replaced session cannot unlock or overwrite the newer session's work.
        var lastAnalysisAt = 0L
        var lastCloudAnalysisAt = 0L
        var lastAnnouncedAt = 0L
        val previousObservation = java.util.concurrent.atomic.AtomicReference("")
        val requestInFlight = AtomicBoolean(false)
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull() ?: run {
                if (sessionEpoch.get() == epoch) stopSelf()
                return
            }
            val map = manager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            val size = jpegSizes.filter { it.width <= 640 && it.height <= 480 }
                .maxByOrNull { it.width * it.height } ?: jpegSizes.minByOrNull { it.width * it.height }
                ?: run {
                    if (sessionEpoch.get() == epoch) stopSelf()
                    return
                }
            reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
            reader?.setOnImageAvailableListener({ source ->
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                var frameForCleanup: ByteArray? = null
                try {
                    if (stopped || sessionEpoch.get() != epoch) return@setOnImageAvailableListener
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        stopped = true
                        sessionEpoch.incrementAndGet()
                        publishState(STATE_OFF)
                        stopSelf()
                        return@setOnImageAvailableListener
                    }
                    if (now - lastAnalysisAt < ANALYSIS_INTERVAL_MS || !requestInFlight.compareAndSet(false, true)) return@setOnImageAvailableListener
                    val buffer = image.planes[0].buffer
                    val jpeg = ByteArray(buffer.remaining()).also { buffer.get(it) }
                    frameForCleanup = jpeg
                    if (jpeg.isEmpty() || jpeg.size > MAX_FRAME_BYTES) {
                        jpeg.fill(0)
                        frameForCleanup = null
                        requestInFlight.set(false)
                        return@setOnImageAvailableListener
                    }
                    lastAnalysisAt = now
                    // Local OCR/object tracking stays on-device; cloud scene understanding is rate-limited.
                    // The camera frame is held only for this request and zeroed after dispatch.
                    LiveFrameIntelligence.analyzeJpeg(jpeg) { localResult ->
                        // ML Kit task listeners may run on the main thread. Keep encrypted
                        // persistence and notification work on this camera worker instead.
                        if (!stopped && sessionEpoch.get() == epoch) handler.post {
                            if (!stopped && sessionEpoch.get() == epoch) {
                                localResult.onSuccess { local ->
                                    runCatching {
                                        val localContext = local.toContext()
                                        if (localContext.isNotBlank()) {
                                            VoiceSessionManager.updateLiveVisualContext(localContext)
                                            EncryptedFeatureStore(applicationContext).apply {
                                                put(PREF_OBSERVATION, localContext).getOrThrow()
                                                put(PREF_OBSERVATION_AT, System.currentTimeMillis().toString()).getOrThrow()
                                            }
                                            updateNotification("Live environment awareness active • local objects/text detected")
                                        }
                                    }.onFailure { error ->
                                        android.util.Log.w("ShraddhaLiveEyes", "Could not persist local frame observation", error)
                                    }
                                }
                            }
                        }
                    }
                    // Translation is an independent, explicit opt-in. Re-check both
                    // consent switches on every frame so revocation takes effect immediately.
                    val translationAllowedNow = getSharedPreferences(AMBIENT_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(PREF_LIVE_TRANSLATION_ENABLED, false) && OnlineAiConsent.isAllowed(this)
                    if (translationAllowedNow && !stopped && sessionEpoch.get() == epoch) {
                        liveTranslationSession?.offerFrame(jpeg)
                    } else {
                        val activeTranslation = liveTranslationSession
                        activeTranslation?.stop()
                        liveTranslationSession = null
                        if (activeTranslation != null) {
                            updateNotification("Live Eyes active • live translation paused (online AI consent is off)")
                        }
                    }
                    val cloudConsent = getSharedPreferences(AMBIENT_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(PREF_CLOUD_ANALYSIS_ENABLED, false) && OnlineAiConsent.isAllowed(this)
                    val backendReadyNow = baseUrl.startsWith("https://") && token.isNotBlank()
                    if (stopped || sessionEpoch.get() != epoch || !AmbientIntelligencePolicy.mayAnalyzeCloudFrame(
                            cameraPermissionGranted = true,
                            cloudAnalysisConsentEnabled = cloudConsent,
                            secureBackendReady = backendReadyNow,
                            nowMs = now,
                            lastAnalysisMs = lastCloudAnalysisAt
                        )) {
                        jpeg.fill(0)
                        frameForCleanup = null
                        if (sessionEpoch.get() == epoch) requestInFlight.set(false)
                        return@setOnImageAvailableListener
                    }
                    lastCloudAnalysisAt = now
                    val prompt = AmbientIntelligencePolicy.buildScenePrompt(
                        assistantName(),
                        previousObservation.get().takeLast(900)
                    )
                    DeviceLinkManager.analyzeScreen(baseUrl, token, visionProvider(), prompt, jpeg, "general") { result ->
                        // The callback owns this frame after dispatch. Release both the
                        // sensitive bytes and this generation's in-flight slot even if
                        // notification, persistence, or voice announcement code throws.
                        try {
                            jpeg.fill(0)
                            if (!stopped && sessionEpoch.get() == epoch) result.onSuccess { raw ->
                                val observation = AmbientIntelligencePolicy.cleanObservation(raw)
                                val previous = previousObservation.get()
                                val changed = observation.isNotBlank() && observation != previous
                                if (changed) {
                                    previousObservation.set(observation)
                                    VoiceSessionManager.updateLiveVisualContext(observation)
                                }
                                updateNotification("Ambient scene understanding active • latest context refreshed")
                                val completedAt = android.os.SystemClock.elapsedRealtime()
                                val companionEnabled = getSharedPreferences(AMBIENT_PREFS, Context.MODE_PRIVATE)
                                    .getBoolean(PREF_PROACTIVE_COMPANION, true)
                                if (companionEnabled && AmbientIntelligencePolicy.shouldAnnounce(
                                        observation, previous, completedAt, lastAnnouncedAt
                                    )) {
                                    lastAnnouncedAt = completedAt
                                    // Speech is only emitted into an already user-started voice session.
                                    // This camera service never starts or activates the microphone.
                                    VoiceSessionManager.announceVisualObservation(
                                        this@LiveEyesCameraService,
                                        observation
                                    )
                                }
                            }.onFailure { error ->
                                updateNotification("दृश्य विश्लेषण उपलब्ध नहीं: " + (error.message ?: "नेटवर्क त्रुटि").take(90))
                            }
                        } catch (error: Exception) {
                            android.util.Log.w("ShraddhaLiveEyes", "Could not finish cloud frame callback", error)
                        } finally {
                            if (sessionEpoch.get() == epoch) requestInFlight.set(false)
                        }
                    }
                    // Ownership has transferred to the cloud callback, which zeroes the frame.
                    frameForCleanup = null
                } catch (_: Exception) {
                    frameForCleanup?.fill(0)
                    frameForCleanup = null
                    if (sessionEpoch.get() == epoch) requestInFlight.set(false)
                } finally {
                    image.close()
                }
            }, handler)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (stopped || sessionEpoch.get() != epoch) {
                        device.close()
                        return
                    }
                    camera = device
                    val surface = reader?.surface ?: run {
                        if (sessionEpoch.get() == epoch) stopSelf()
                        return
                    }
                    try {
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                        }.build()
                        device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (stopped || sessionEpoch.get() != epoch || camera !== device) { session.close(); return }
                                runCatching { session.setRepeatingRequest(request, null, handler) }
                                    .onSuccess {
                                        if (!stopped && sessionEpoch.get() == epoch) publishState(STATE_ACTIVE)
                                    }
                                    .onFailure { if (sessionEpoch.get() == epoch) stopSelf() }
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                if (sessionEpoch.get() == epoch) stopSelf()
                            }
                        }, handler)
                    } catch (_: Exception) {
                        if (sessionEpoch.get() == epoch) stopSelf()
                    }
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (camera === device) camera = null
                    if (sessionEpoch.get() == epoch) stopSelf()
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (camera === device) camera = null
                    if (sessionEpoch.get() == epoch) stopSelf()
                }
            }, handler)
        } catch (_: SecurityException) {
            if (sessionEpoch.get() == epoch) stopSelf()
        } catch (_: Exception) {
            if (sessionEpoch.get() == epoch) stopSelf()
        }
    }

    private fun closeCamera() {
        runCatching { camera?.close() }; camera = null
        runCatching { reader?.close() }; reader = null
        worker?.quitSafely(); worker = null
    }

    override fun onDestroy() {
        stopped = true
        sessionEpoch.incrementAndGet()
        liveTranslationSession?.stop()
        liveTranslationSession = null
        publishState(STATE_OFF)
        EncryptedFeatureStore(applicationContext).apply {
            remove(PREF_OBSERVATION)
            remove(PREF_OBSERVATION_AT)
            remove(PREF_TRANSLATION)
            remove(PREF_TRANSLATION_AT)
        }
        closeCamera()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun publishState(state: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREF_STATE, state)
            .putInt(PREF_PID, android.os.Process.myPid())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "shraddha_live_eyes_state"
        const val AMBIENT_PREFS = "shraddha_ambient_settings"
        const val PREF_PROACTIVE_COMPANION = "proactive_companion_enabled"
        const val PREF_CLOUD_ANALYSIS_ENABLED = "cloud_scene_analysis_consent"
        const val PREF_LIVE_TRANSLATION_ENABLED = "live_visual_translation_consent"
        private const val PREF_TRANSLATION = "live_visual_translation_latest"
        private const val PREF_TRANSLATION_AT = "live_visual_translation_latest_at"
        private const val PREF_STATE = "state"
        private const val PREF_PID = "pid"
        private const val PREF_OBSERVATION = "live_eyes_latest_observation"
        private const val PREF_OBSERVATION_AT = "live_eyes_latest_observation_at"
        private const val OBSERVATION_MAX_AGE_MS = 60_000L
        const val STATE_OFF = "OFF"
        const val STATE_STARTING = "STARTING"
        const val STATE_ACTIVE = "ACTIVE"

        fun getLatestObservation(context: Context): String {
            val store = EncryptedFeatureStore(context.applicationContext)
            if (getState(context) != STATE_ACTIVE) {
                store.remove(PREF_OBSERVATION)
                store.remove(PREF_OBSERVATION_AT)
                return ""
            }
            val timestamp = store.get(PREF_OBSERVATION_AT).getOrDefault("").toLongOrNull() ?: run {
                store.remove(PREF_OBSERVATION)
                return ""
            }
            val age = System.currentTimeMillis() - timestamp
            if (age !in 0..OBSERVATION_MAX_AGE_MS) {
                store.remove(PREF_OBSERVATION)
                store.remove(PREF_OBSERVATION_AT)
                return ""
            }
            return store.get(PREF_OBSERVATION).getOrDefault("").take(1_200)
        }

        fun getState(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getInt(PREF_PID, -1) != android.os.Process.myPid()) return STATE_OFF
            return prefs.getString(PREF_STATE, STATE_OFF) ?: STATE_OFF
        }

        fun getLatestTranslation(context: Context): String {
            val store = EncryptedFeatureStore(context.applicationContext)
            if (getState(context) != STATE_ACTIVE) {
                store.remove(PREF_TRANSLATION)
                store.remove(PREF_TRANSLATION_AT)
                return ""
            }
            val timestamp = store.get(PREF_TRANSLATION_AT).getOrDefault("").toLongOrNull() ?: run {
                store.remove(PREF_TRANSLATION)
                return ""
            }
            val age = System.currentTimeMillis() - timestamp
            if (age !in 0..OBSERVATION_MAX_AGE_MS) {
                store.remove(PREF_TRANSLATION)
                store.remove(PREF_TRANSLATION_AT)
                return ""
            }
            return store.get(PREF_TRANSLATION).getOrDefault("").take(1_200)
        }

        const val ACTION_START = "in.shraddha.ai.action.LIVE_EYES_START"
        const val ACTION_STOP = "in.shraddha.ai.action.LIVE_EYES_STOP"
        private const val NOTIFICATION_ID = 73
        private const val ANALYSIS_INTERVAL_MS = 2800L
        private const val MAX_FRAME_BYTES = 2_500_000
    }
}
