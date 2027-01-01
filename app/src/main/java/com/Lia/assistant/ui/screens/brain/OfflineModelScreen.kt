package com.Lia.assistant.ui.screens.brain

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.brain.LocalOfflineLlm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding

private const val MODEL_PREFS = "shraddha_offline_model"
private const val MODEL_PATH_KEY = "active_model_path"

@Composable
fun OfflineModelScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE) }
    var modelPath by remember { mutableStateOf(prefs.getString(MODEL_PATH_KEY, "").orEmpty()) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Import a LiteRT-LM .litertlm model to run local text AI on this phone." else "इस फोन पर लोकल टेक्स्ट AI चलाने के लिए LiteRT-LM .litertlm मॉडल इम्पोर्ट करें।") }
    var report by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }

    fun importModel(uri: Uri) {
        working = true
        status = if (isEnglishUi) "Copying model to the app’s private storage…" else "मॉडल को ऐप की निजी स्टोरेज में कॉपी किया जा रहा है…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
                    }.orEmpty()
                    require(displayName.substringAfterLast('.', "").equals("litertlm", true)) {
                        "Choose a .litertlm model file. Other formats are not supported by this runtime."
                    }
                    val folder = File(context.filesDir, "offline-models").apply { mkdirs() }
                    val target = File(folder, "active.litertlm")
                    val temporary = File(folder, "active.litertlm.part")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temporary.outputStream().buffered().use { output ->
                            val buffer = ByteArray(1024 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= MAX_MODEL_BYTES) { "Model file exceeds the 5 GB import safety limit." }
                                output.write(buffer, 0, count)
                            }
                            buffer.fill(0)
                        }
                    } ?: error("Android could not open the selected model file.")
                    require(temporary.length() >= MIN_MODEL_BYTES) { "Model file is too small to be a valid LiteRT-LM model." }
                    val backup = File(folder, "previous.litertlm.bak")
                    if (backup.exists()) backup.delete()
                    val hadPrevious = target.exists()
                    if (hadPrevious) require(target.renameTo(backup)) { "Could not preserve the previous model before replacing it." }
                    if (!temporary.renameTo(target)) {
                        if (hadPrevious) backup.renameTo(target)
                        error("Could not finalize the imported model file; previous model was restored where possible.")
                    }
                    backup.delete()
                    target.absolutePath
                }
            }
            working = false
            result.onSuccess { path ->
                modelPath = path
                prefs.edit().putString(MODEL_PATH_KEY, path).apply()
                status = if (isEnglishUi) "Model imported into private app storage. Check RAM and storage before loading." else "मॉडल ऐप की निजी स्टोरेज में इम्पोर्ट हो गया। लोड करने से पहले RAM और स्टोरेज की जाँच करें।"
                answer = ""
            }.onFailure { error ->
                runCatching { File(context.filesDir, "offline-models/active.litertlm.part").delete() }
                status = error.localizedMessage ?: "Model import failed."
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = if (isEnglishUi) "Offline AI model" else "ऑफलाइन AI मॉडल", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(if (isEnglishUi) "AI model on this device" else "डिवाइस पर AI मॉडल", color = colors.accent)
                Text(if (modelPath.isBlank()) if (isEnglishUi) "No model imported" else "कोई मॉडल इम्पोर्ट नहीं हुआ" else File(modelPath).name, color = colors.textPrimary)
                Text(status, color = colors.textSecondary)
                NovaButton(
                    text = if (isEnglishUi) "Import .LITERTLM model" else ".LITERTLM मॉडल इम्पोर्ट करें",
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth()
                )
                if (modelPath.isNotBlank()) {
                    NovaButton(
                        text = if (isEnglishUi) "Check device RAM and storage" else "डिवाइस RAM और स्टोरेज जाँचें",
                        onClick = {
                            working = true
                            scope.launch {
                                val check = withContext(Dispatchers.IO) { runCatching { LocalOfflineLlm.checkDevice(context, modelPath) } }
                                working = false
                                check.onSuccess { report = it.report; status = if (it.allowed) { if (isEnglishUi) "Initial device check passed. The model may still fail on unsupported hardware." else "डिवाइस की शुरुआती जाँच सफल। असमर्थित हार्डवेयर पर मॉडल फिर भी शुरू न हो पाए।" } else { if (isEnglishUi) "Device check failed. Choose a smaller quantized model or free memory." else "डिवाइस की जाँच में रुकावट आई। छोटा quantized मॉडल चुनें या मेमोरी खाली करें।" } }
                                    .onFailure { status = it.localizedMessage ?: "डिवाइस जाँच विफल।" }
                            }
                        },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.SECONDARY
                    )
                    NovaButton(
                        text = if (isEnglishUi) "Remove imported model" else "इम्पोर्ट किया मॉडल हटाएँ",
                        onClick = { showRemove = true },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.TEXT
                    )
                }
                if (report.isNotBlank()) Text(report, color = colors.textSecondary)
            }
        }
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(if (isEnglishUi) "Local AI • no automatic cloud fallback" else "लोकल AI • क्लाउड पर स्वचालित स्विच नहीं", color = colors.accent)
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(6000) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isEnglishUi) "Enter your prompt in Hindi or English…" else "हिंदी या English में अपना निर्देश लिखें…") },
                    minLines = 2
                )
                NovaButton(
                    text = if (working) { if (isEnglishUi) "Processing…" else "प्रोसेस हो रहा है…" } else { if (isEnglishUi) "Run offline model" else "ऑफलाइन मॉडल चलाएँ" },
                    onClick = {
                        if (modelPath.isBlank()) {
                            status = if (isEnglishUi) "Import a .litertlm model first." else "पहले .litertlm मॉडल इम्पोर्ट करें।"
                        } else {
                            working = true
                            answer = ""
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { LocalOfflineLlm.generate(context, modelPath, prompt) }
                                }
                                working = false
                                result.onSuccess { answer = it; status = LocalOfflineLlm.lastRuntimeInfo }
                                    .onFailure { status = it.localizedMessage ?: "ऑफलाइन AI प्रक्रिया विफल।" }
                            }
                        }
                    },
                    enabled = !working && modelPath.isNotBlank() && prompt.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (answer.isNotBlank()) Text(answer, color = colors.textPrimary)
                Text(if (isEnglishUi) "This feature works only after you import compatible model weights. Model files are not bundled in the APK because their size and licenses vary. No fabricated answer or automatic cloud fallback is used." else "यह सुविधा तभी चलेगी जब आप संगत मॉडल वेट्स इम्पोर्ट करेंगे। मॉडल का आकार और लाइसेंस अलग-अलग होने के कारण मॉडल फ़ाइलें APK में शामिल नहीं हैं। कोई नकली जवाब या स्वचालित क्लाउड विकल्प उपयोग नहीं होता।", color = colors.textSecondary)
            }
        }
    }

    if (showRemove) {
        AlertDialog(
            onDismissRequest = { showRemove = false },
            title = { Text(if (isEnglishUi) "Remove offline model?" else "ऑफलाइन मॉडल हटाएँ?") },
            text = { Text(if (isEnglishUi) "This removes the imported model from private app storage and closes the active local model." else "इससे ऐप की निजी स्टोरेज में मौजूद इम्पोर्ट किया गया मॉडल हटेगा और सक्रिय लोकल मॉडल बंद हो जाएगा।") },
            confirmButton = {
                NovaButton(text = if (isEnglishUi) "Remove" else "हटाएँ", onClick = {
                    showRemove = false
                    working = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                LocalOfflineLlm.close()
                                val file = File(modelPath)
                                if (file.exists()) require(file.delete()) { "मॉडल फ़ाइल हटाई नहीं जा सकी।" }
                            }
                        }
                        working = false
                        result.onSuccess {
                            prefs.edit().remove(MODEL_PATH_KEY).apply()
                            modelPath = ""
                            report = ""
                            answer = ""
                            status = if (isEnglishUi) "Imported model removed." else "इम्पोर्ट किया गया मॉडल हटा दिया गया।"
                        }.onFailure { status = it.localizedMessage ?: "मॉडल हटाया नहीं जा सका।" }
                    }
                })
            },
            dismissButton = { NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", onClick = { showRemove = false }, type = NovaButtonType.TEXT) }
        )
    }
}

private const val MIN_MODEL_BYTES = 10_000_000L
private const val MAX_MODEL_BYTES = 5L * 1024L * 1024L * 1024L
