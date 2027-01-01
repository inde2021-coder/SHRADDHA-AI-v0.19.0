package com.Lia.assistant.ui.screens.vision

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.FloatBuffer
import java.nio.ByteOrder
import java.nio.ByteBuffer
import android.view.WindowManager
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import com.google.ar.core.ArCoreApk
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.vision.ArWorldMappingEngine
import `in`.shraddha.ai.vision.VisualEngineCapability
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun ArMappingScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val colors = LocalNovaColors.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? Activity
    var cameraGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var installRequested by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var surface by remember { mutableStateOf<GLSurfaceView?>(null) }
    var engine by remember { mutableStateOf<ArWorldMappingEngine?>(null) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Checking ARCore availability…" else "ARCore उपलब्धता जाँची जा रही है…") }
    var stats by remember { mutableStateOf(if (isEnglishUi) "No AR tracking session." else "कोई AR ट्रैकिंग सत्र नहीं है।") }
    var survey by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraGranted = granted
        status = if (isEnglishUi) { if (granted) "Camera permission granted. Tap Start Mapping." else "Camera permission denied; AR mapping cannot start." } else { if (granted) "कैमरा अनुमति मिल गई। मैपिंग शुरू करें।" else "कैमरा अनुमति नहीं मिली; AR मैपिंग शुरू नहीं हो सकती।" }
    }

    LaunchedEffect(context) {
        status = runCatching {
            VisualEngineCapability.fromArCoreStatus(ArCoreApk.getInstance().checkAvailability(context).toString()).userMessage
        }.getOrElse { if (isEnglishUi) "AR mapping status unavailable. Visual Lens camera + AI remains available without ARCore." else "AR मैपिंग की स्थिति उपलब्ध नहीं है। Visual Lens का कैमरा + AI ARCore के बिना भी काम करता है।" }
    }

    fun startMapping() {
        val host = activity ?: run { status = if (isEnglishUi) "AR mapping requires an Android Activity." else "AR मैपिंग के लिए Android Activity आवश्यक है।"; return }
        if (!cameraGranted) { permissionLauncher.launch(Manifest.permission.CAMERA); return }
        try {
            val capability = VisualEngineCapability.fromArCoreStatus(
                ArCoreApk.getInstance().checkAvailability(context).toString()
            )
            if (!capability.arMappingAvailable) {
                status = capability.userMessage
                running = false
                return
            }
            when (ArCoreApk.getInstance().requestInstall(host, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    installRequested = true
                    status = if (isEnglishUi) "Install or update ARCore, then tap Start Mapping again." else "ARCore इंस्टॉल या अपडेट करें, फिर मैपिंग शुरू करें।"
                    return
                }
                ArCoreApk.InstallStatus.INSTALLED -> Unit
            }
            val mapper = ArWorldMappingEngine(context)
            engine?.close()
            engine = mapper
            running = true
            status = if (isEnglishUi) "ARCore is starting. Move the phone slowly across the room." else "ARCore शुरू हो रहा है। फ़ोन को कमरे में धीरे-धीरे घुमाएँ।"
        } catch (error: Exception) {
            status = if (isEnglishUi) "ARCore could not start: ${error.localizedMessage ?: "unknown error"}" else "ARCore शुरू नहीं हो सका: ${error.localizedMessage ?: "अज्ञात त्रुटि"}"
            running = false
        }
    }

    fun stopMapping() {
        running = false
        surface?.onPause()
        survey = runCatching { engine?.exportSurveyJson().orEmpty() }.getOrDefault("")
        engine?.close()
        engine = null
        stats = if (isEnglishUi) "Mapping stopped. Survey contains sparse pose, plane and depth metadata." else "मैपिंग रुक गई। सर्वे में सीमित pose, plane और depth जानकारी है।"
        status = if (isEnglishUi) "Mapping stopped." else "मैपिंग रोक दी गई।"
    }

    DisposableEffect(lifecycleOwner, surface, engine) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { if (running) { surface?.onResume(); engine?.resume() } }
                Lifecycle.Event.ON_PAUSE -> { surface?.onPause(); engine?.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(engine) {
        onDispose {
            surface?.onPause()
            engine?.close()
        }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = if (isEnglishUi) "AR World Mapping" else "AR वर्ल्ड मैपिंग", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Optional AR world mapping" else "वैकल्पिक AR वर्ल्ड मैपिंग", color = colors.textPrimary)
                Text(status, color = colors.textSecondary)
                Text(stats, color = colors.textSecondary)
                Text(if (isEnglishUi) "ARCore is optional and is used only for 3D world mapping. Shraddha Visual Lens camera, OCR and AI scene understanding also work without ARCore." else "ARCore वैकल्पिक है और केवल 3D वर्ल्ड मैपिंग के लिए उपयोग होता है। Shraddha Visual Lens का कैमरा, OCR और AI दृश्य समझ ARCore के बिना भी काम करते हैं।", color = colors.textSecondary)
            }
        }
        if (running) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(260.dp),
                factory = { viewContext ->
                    GLSurfaceView(viewContext).apply {
                        setEGLContextClientVersion(2)
                        preserveEGLContextOnPause = true
                        val activeEngine = requireNotNull(engine)
                        setRenderer(ArSurveyRenderer(viewContext, activeEngine) { sample ->
                            stats = sample
                        })
                        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                        onResume()
                        surface = this
                    }
                },
                update = { surface = it }
            )
        }
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaButton(
                    text = if (isEnglishUi) { if (running) "Stop and save survey" else if (cameraGranted) "Start mapping" else "Grant camera permission" } else { if (running) "सर्वे रोकें और सेव करें" else if (cameraGranted) "मैपिंग शुरू करें" else "कैमरा अनुमति दें" },
                    onClick = {
                        if (running) stopMapping() else startMapping()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = if (running) NovaButtonType.SECONDARY else NovaButtonType.PRIMARY
                )
                if (survey.isNotBlank()) {
                    NovaButton(
                        text = if (isEnglishUi) "Copy survey JSON" else "सर्वे JSON कॉपी करें",
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText(if (isEnglishUi) "Shraddha AR survey" else "श्रद्धा AR सर्वे", survey))
                            status = if (isEnglishUi) "Survey JSON copied to clipboard." else "सर्वे JSON क्लिपबोर्ड पर कॉपी हुआ।"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.SECONDARY
                    )
                }
            }
        }
        Text(if (isEnglishUi) "This screen records ARCore camera pose, detected planes, point-cloud count and supported depth range. It does not create a dense textured 3D mesh or a CAD-grade scan." else "यह स्क्रीन ARCore कैमरा पोज़, पहचाने गए प्लेन, पॉइंट-क्लाउड संख्या और समर्थित डेप्थ रेंज रिकॉर्ड करती है। यह घना टेक्सचर्ड 3D मेश या CAD-स्तर का स्कैन नहीं बनाती।", color = colors.textSecondary)
    }
}

private class ArSurveyRenderer(
    private val context: Context,
    private val engine: ArWorldMappingEngine,
    private val onSample: (String) -> Unit
) : GLSurfaceView.Renderer {
    private var textureId = 0
    private var program = 0
    private var lastUiUpdate = 0L
    private val positions = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val texCoords = floatBuffer(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.025f, 0.035f, 0.06f, 1f)
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER,
            "attribute vec4 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord; void main(){ gl_Position=aPosition; vTexCoord=aTexCoord; }")
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES sTexture; varying vec2 vTexCoord; void main(){ gl_FragColor=texture2D(sTexture,vTexCoord); }")
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) onSample("Camera preview shader failed: " + GLES20.glGetProgramInfoLog(program).take(160))
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        runCatching { engine.start(textureId) }.onFailure { onSample("ARCore session error: ${it.message}") }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val rotation = runCatching { (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation }.getOrDefault(Surface.ROTATION_0)
        engine.setDisplayGeometry(rotation, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val sample = engine.update() ?: return
        drawCameraBackground()
        val now = System.currentTimeMillis()
        if (now - lastUiUpdate >= 750L) {
            lastUiUpdate = now
            onSample(
                "Tracking: ${if (sample.tracking) "ACTIVE" else "SEARCHING"} • Planes: ${sample.trackedPlanes.size} • Points: ${sample.pointCount} • Depth: ${if (sample.depthSupported) "ON" else "UNSUPPORTED"} • Valid depth pixels: ${sample.validDepthSamples}" +
                    (sample.minDepthMm?.let { " • Range: ${it}–${sample.maxDepthMm} mm" } ?: "")
            )
        }
    }

    private fun drawCameraBackground() {
        if (program == 0) return
        val transformed = engine.cameraTextureCoordinates() ?: return
        texCoords.clear()
        texCoords.put(transformed)
        texCoords.position(0)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "sTexture"), 0)
        val positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        val textureHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glEnableVertexAttribArray(textureHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, positions)
        GLES20.glVertexAttribPointer(textureHandle, 2, GLES20.GL_FLOAT, false, 0, texCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(textureHandle)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] != 0) { "Camera shader compilation failed: " + GLES20.glGetShaderInfoLog(shader).take(160) }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values); position(0) }
}
