package com.Lia.assistant.ui.screens.brain

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import `in`.shraddha.ai.learning.OnDeviceTranslationRuntime
import com.Lia.assistant.voice.EnglishOfflineAsrRuntime
import com.Lia.assistant.voice.OfflineShraddhaVoiceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import java.io.File

private const val MODEL_PREFS = "shraddha_offline_model"
private const val MODEL_PATH_KEY = "active_model_path"

@Composable
fun OfflineModelScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(MODEL_PREFS, Context.MODE_PRIVATE) }
    var modelPath by remember { mutableStateOf(prefs.getString(MODEL_PATH_KEY, "").orEmpty()) }
    var status by remember { mutableStateOf("इस फोन पर लोकल टेक्स्ट AI चलाने के लिए LiteRT-LM .litertlm मॉडल इम्पोर्ट करें।") }
    var report by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }
    var englishAsrInstalled by remember { mutableStateOf(EnglishOfflineAsrRuntime.isInstalled(context)) }
    var selectedVoiceLanguage by remember { mutableStateOf(OfflineShraddhaVoiceRuntime.Language.HINDI) }
    var voiceLanguageMenu by remember { mutableStateOf(false) }
    var voiceStatus by remember {
        mutableStateOf(OfflineShraddhaVoiceRuntime.status(context, OfflineShraddhaVoiceRuntime.Language.HINDI).detail)
    }
    var translationSource by remember { mutableStateOf("hi") }
    var translationTarget by remember { mutableStateOf("en") }
    var translationInput by remember { mutableStateOf("") }
    var translationOutput by remember { mutableStateOf("") }
    var translationSourceMenu by remember { mutableStateOf(false) }
    var translationTargetMenu by remember { mutableStateOf(false) }
    val translationLanguages = listOf("hi" to "हिन्दी", "en" to "English", "mr" to "मराठी")

    fun importModel(uri: Uri) {
        working = true
        status = "मॉडल को ऐप की निजी स्टोरेज में कॉपी किया जा रहा है…"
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
                status = "मॉडल ऐप की निजी स्टोरेज में इम्पोर्ट हो गया। लोड करने से पहले RAM और स्टोरेज की जाँच करें।"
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

    val voiceFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            working = true
            voiceStatus = "वॉइस पैक की फाइलें और SHA-256 जाँची जा रही हैं…"
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    OfflineShraddhaVoiceRuntime.installFromTree(
                        context.applicationContext, uri, selectedVoiceLanguage
                    )
                }
                working = false
                result.onSuccess { voiceStatus = it.detail }
                    .onFailure { voiceStatus = it.localizedMessage ?: "Voice pack import failed." }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().nightSky().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "ऑफलाइन AI मॉडल", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("डिवाइस पर AI मॉडल", color = colors.accent)
                Text(if (modelPath.isBlank()) "कोई मॉडल इम्पोर्ट नहीं हुआ" else File(modelPath).name, color = colors.textPrimary)
                Text(status, color = colors.textSecondary)
                NovaButton(
                    text = ".LITERTLM मॉडल इम्पोर्ट करें",
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth()
                )
                if (modelPath.isNotBlank()) {
                    NovaButton(
                        text = "डिवाइस RAM और स्टोरेज जाँचें",
                        onClick = {
                            working = true
                            scope.launch {
                                val check = withContext(Dispatchers.IO) { runCatching { LocalOfflineLlm.checkDevice(context, modelPath) } }
                                working = false
                                check.onSuccess { report = it.report; status = if (it.allowed) "डिवाइस की शुरुआती जाँच सफल। असमर्थित हार्डवेयर पर मॉडल फिर भी शुरू न हो पाए।" else "डिवाइस की जाँच में रुकावट आई। छोटा quantized मॉडल चुनें या मेमोरी खाली करें।" }
                                    .onFailure { status = it.localizedMessage ?: "डिवाइस जाँच विफल।" }
                            }
                        },
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.SECONDARY
                    )
                    NovaButton(
                        text = "इम्पोर्ट किया मॉडल हटाएँ",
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
                Text("लोकल AI • क्लाउड पर स्वचालित स्विच नहीं", color = colors.accent)
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(6000) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("हिंदी या English में अपना निर्देश लिखें…") },
                    minLines = 2
                )
                NovaButton(
                    text = if (working) "प्रोसेस हो रहा है…" else "ऑफलाइन मॉडल चलाएँ",
                    onClick = {
                        if (modelPath.isBlank()) {
                            status = "पहले .litertlm मॉडल इम्पोर्ट करें।"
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
                Text("यह सुविधा तभी चलेगी जब आप संगत मॉडल वेट्स इम्पोर्ट करेंगे। मॉडल का आकार और लाइसेंस अलग-अलग होने के कारण मॉडल फ़ाइलें APK में शामिल नहीं हैं। कोई नकली जवाब या स्वचालित क्लाउड विकल्प उपयोग नहीं होता।", color = colors.textSecondary)
            }
        }
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("ऑफलाइन आवाज़ लाइब्रेरी", color = colors.accent)
                Text("हिंदी, मराठी, संस्कृत और English के लिए लाइसेंस सहित Piper/VITS voice pack फ़ोल्डर इम्पोर्ट करें। हर फ़ाइल का SHA-256 manifest अनिवार्य है।", color = colors.textSecondary)
                Box {
                    NovaButton(
                        text = "भाषा: ${selectedVoiceLanguage.name.lowercase()}",
                        onClick = { voiceLanguageMenu = true },
                        enabled = !working,
                        type = NovaButtonType.SECONDARY
                    )
                    DropdownMenu(expanded = voiceLanguageMenu, onDismissRequest = { voiceLanguageMenu = false }) {
                        OfflineShraddhaVoiceRuntime.Language.entries.forEach { language ->
                            DropdownMenuItem(text = { Text(language.name.lowercase().replaceFirstChar { it.uppercase() }) }, onClick = {
                                selectedVoiceLanguage = language
                                voiceLanguageMenu = false
                                voiceStatus = OfflineShraddhaVoiceRuntime.status(context, language).detail
                            })
                        }
                    }
                }
                Text(voiceStatus, color = colors.textSecondary)
                NovaButton(
                    text = if (working) "कृपया प्रतीक्षा करें…" else "Voice pack फ़ोल्डर इम्पोर्ट करें",
                    onClick = { voiceFolderPicker.launch(null) },
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("English Offline Speech Recognition", color = colors.accent)
                Text(
                    if (englishAsrInstalled) "English speech model verified और डिवाइस में इंस्टॉल है।"
                    else "Parakeet English ASR मॉडल पहली बार डाउनलोड होगा। SHA-256 जाँच के बाद ही इंस्टॉल होगा।",
                    color = colors.textSecondary
                )
                NovaButton(
                    text = when {
                        working -> "कृपया प्रतीक्षा करें…"
                        englishAsrInstalled -> "English ASR इंस्टॉल है"
                        else -> "English ASR डाउनलोड करें"
                    },
                    onClick = {
                        working = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    EnglishOfflineAsrRuntime.download(context.applicationContext)
                                }
                            }
                            working = false
                            result.onSuccess {
                                englishAsrInstalled = EnglishOfflineAsrRuntime.isInstalled(context)
                                status = "English offline ASR डाउनलोड और इंस्टॉल हो गया।"
                            }.onFailure { status = it.localizedMessage ?: "English ASR डाउनलोड विफल।" }
                        }
                    },
                    enabled = !working && !englishAsrInstalled,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("ऑफलाइन अनुवाद", color = colors.accent)
                Text("Hindi, English और Marathi के अनुवाद मॉडल पहली बार डाउनलोड होंगे। इसके बाद अनुवाद इसी डिवाइस पर होगा।", color = colors.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        NovaButton(
                            text = "से: ${translationLanguages.first { it.first == translationSource }.second}",
                            onClick = { translationSourceMenu = true },
                            enabled = !working,
                            type = NovaButtonType.SECONDARY
                        )
                        DropdownMenu(expanded = translationSourceMenu, onDismissRequest = { translationSourceMenu = false }) {
                            translationLanguages.filter { it.first != translationTarget }.forEach { (code, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    translationSource = code
                                    translationSourceMenu = false
                                })
                            }
                        }
                    }
                    Box {
                        NovaButton(
                            text = "में: ${translationLanguages.first { it.first == translationTarget }.second}",
                            onClick = { translationTargetMenu = true },
                            enabled = !working,
                            type = NovaButtonType.SECONDARY
                        )
                        DropdownMenu(expanded = translationTargetMenu, onDismissRequest = { translationTargetMenu = false }) {
                            translationLanguages.filter { it.first != translationSource }.forEach { (code, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    translationTarget = code
                                    translationTargetMenu = false
                                })
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = translationInput,
                    onValueChange = { translationInput = it.take(20_000) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("अनुवाद के लिए टेक्स्ट लिखें…") },
                    minLines = 2,
                    enabled = !working
                )
                NovaButton(
                    text = if (working) "अनुवाद हो रहा है…" else "ऑफलाइन अनुवाद करें",
                    onClick = {
                        working = true
                        translationOutput = ""
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    OnDeviceTranslationRuntime.translate(
                                        context.applicationContext,
                                        translationSource,
                                        translationTarget,
                                        translationInput
                                    ).await()
                                }
                            }
                            working = false
                            result.onSuccess { translationOutput = it }
                                .onFailure { status = it.localizedMessage ?: "ऑफलाइन अनुवाद विफल।" }
                        }
                    },
                    enabled = !working && translationInput.isNotBlank() &&
                        OnDeviceTranslationRuntime.isSupportedPair(translationSource, translationTarget),
                    modifier = Modifier.fillMaxWidth()
                )
                if (translationOutput.isNotBlank()) Text(translationOutput, color = colors.textPrimary)
            }
        }
    }

    if (showRemove) {
        AlertDialog(
            onDismissRequest = { showRemove = false },
            title = { Text("ऑफलाइन मॉडल हटाएँ?") },
            text = { Text("इससे ऐप की निजी स्टोरेज में मौजूद इम्पोर्ट किया गया मॉडल हटेगा और सक्रिय लोकल मॉडल बंद हो जाएगा।") },
            confirmButton = {
                NovaButton(text = "हटाएँ", onClick = {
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
                            status = "इम्पोर्ट किया गया मॉडल हटा दिया गया।"
                        }.onFailure { status = it.localizedMessage ?: "मॉडल हटाया नहीं जा सका।" }
                    }
                })
            },
            dismissButton = { NovaButton(text = "रद्द करें", onClick = { showRemove = false }, type = NovaButtonType.TEXT) }
        )
    }
}

private const val MIN_MODEL_BYTES = 10_000_000L
private const val MAX_MODEL_BYTES = 5L * 1024L * 1024L * 1024L
