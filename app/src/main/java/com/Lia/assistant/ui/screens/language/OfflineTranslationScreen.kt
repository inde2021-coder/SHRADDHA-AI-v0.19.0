package com.Lia.assistant.ui.screens.language

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.language.OfflineTranslationRuntime
import com.Lia.assistant.voice.LanguageDetector
import `in`.shraddha.ai.link.DeviceLinkManager
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OfflineTranslationScreen(navController: NavController) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val languages = OfflineTranslationRuntime.Language.entries
    var sourceCode by remember { mutableStateOf("auto") }
    var target by remember { mutableStateOf(OfflineTranslationRuntime.Language.HINDI) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var targetExpanded by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("पहले अपनी भाषा के मॉडल डाउनलोड करें। उसके बाद अनुवाद बिना इंटरनेट चलेगा।") }
    var installed by remember { mutableStateOf<Set<OfflineTranslationRuntime.Language>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    val pcLanguageOptions = listOf("hi" to "हिन्दी", "en" to "English", "mr" to "मराठी", "sa" to "संस्कृत")
    var pcDevices by remember { mutableStateOf(emptyList<DeviceLinkManager.PairedDeviceSnapshot>()) }
    var selectedPcId by remember { mutableStateOf("") }
    var pcSource by remember { mutableStateOf("auto") }
    var pcTarget by remember { mutableStateOf("sa") }
    var pcDeviceExpanded by remember { mutableStateOf(false) }
    var pcSourceExpanded by remember { mutableStateOf(false) }
    var pcTargetExpanded by remember { mutableStateOf(false) }
    var pcStatus by remember { mutableStateOf("Sanskrit सहित चार भाषाओं के लिए paired Windows PC का offline model उपयोग करें।") }
    fun refreshWindowsDevices() {
        pcDevices = DeviceLinkManager.pairedDevices().filter {
            it.online && it.platform.contains("windows", ignoreCase = true)
        }
        if (pcDevices.none { it.id == selectedPcId }) selectedPcId = pcDevices.firstOrNull()?.id.orEmpty()
    }
    val autoDetection = remember(input, sourceCode) {
        if (sourceCode == "auto" && input.isNotBlank()) LanguageDetector.analyze(input) else null
    }

    suspend fun refreshPacks() {
        installed = withContext(Dispatchers.IO) { OfflineTranslationRuntime.installedPacks() }
    }
    LaunchedEffect(Unit) {
        navController.previousBackStackEntry?.savedStateHandle?.get<String>("offline_translation_input")?.let { pending ->
            input = pending
            navController.previousBackStackEntry?.savedStateHandle?.remove<String>("offline_translation_input")
        }
        refreshWindowsDevices()
        runCatching { refreshPacks() }
            .onFailure { status = "भाषा पैक स्थिति नहीं मिली: ${it.message ?: "अज्ञात त्रुटि"}" }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = { navController.popBackStack() }) { Text("← वापस", color = colors.accent) }
        Text("ऑफ़लाइन अनुवाद", color = colors.textPrimary, fontSize = 22.sp)
        Text("अनुवाद डिवाइस पर होता है। यदि आप परिणाम Chat में भेजते हैं, तो Chat आपकी सामान्य AI provider और privacy settings का उपयोग करेगा।", color = colors.textSecondary, fontSize = 12.sp)

        NovaGlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("भाषा पैक", color = colors.accent)
                Text("हर चुनी हुई भाषा का मॉडल Wi-Fi पर डाउनलोड करें। डाउनलोड पूरा होने के बाद उस भाषा का अनुवाद डिवाइस पर चलेगा।", color = colors.textSecondary, fontSize = 12.sp)
                languages.forEach { language ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(language.label, color = colors.textPrimary)
                            Text(
                                when {
                                    language in installed -> "डाउनलोड और तैयार"
                                    else -> "डाउनलोड नहीं हुआ"
                                },
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (language in installed) {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    status = "${language.label} पैक हटाया जा रहा है…"
                                    runCatching { withContext(Dispatchers.IO) { OfflineTranslationRuntime.delete(language) } }
                                        .onSuccess { status = "${language.label} पैक हटा दिया गया।" }
                                        .onFailure { status = "पैक नहीं हट पाया: ${it.message ?: "अज्ञात त्रुटि"}" }
                                    runCatching { refreshPacks() }
                                    busy = false
                                }
                            }) { Text("हटाएँ", color = colors.accent) }
                        } else {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    status = "${language.label} मॉडल डाउनलोड हो रहा है…"
                                    runCatching { withContext(Dispatchers.IO) { OfflineTranslationRuntime.download(language) } }
                                        .onSuccess { status = "${language.label} मॉडल डाउनलोड हो गया।" }
                                        .onFailure { status = "डाउनलोड विफल: ${it.message ?: "अज्ञात त्रुटि"}" }
                                    runCatching { refreshPacks() }
                                    busy = false
                                }
                            }) { Text("डाउनलोड", color = colors.accent) }
                        }
                    }
                }
            }
        }

        NovaGlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("अनुवाद करें", color = colors.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("से", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { sourceExpanded = true }, enabled = !busy) {
                            Text(if (sourceCode == "auto") "स्वतः पहचानें (Auto)" else languages.first { it.code == sourceCode }.label, color = colors.textPrimary)
                        }
                        DropdownMenu(expanded = sourceExpanded, onDismissRequest = { sourceExpanded = false }) {
                            DropdownMenuItem(text = { Text("स्वतः पहचानें (Auto)") }, onClick = { sourceCode = "auto"; sourceExpanded = false; output = "" })
                            languages.filter { it != target }.forEach { language ->
                                DropdownMenuItem(text = { Text(language.label) }, onClick = { sourceCode = language.code; sourceExpanded = false; output = "" })
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("में", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { targetExpanded = true }, enabled = !busy) { Text(target.label, color = colors.textPrimary) }
                        DropdownMenu(expanded = targetExpanded, onDismissRequest = { targetExpanded = false }) {
                            languages.filter { sourceCode == "auto" || it.code != sourceCode }.forEach { language ->
                                DropdownMenuItem(text = { Text(language.label) }, onClick = { target = language; targetExpanded = false; output = "" })
                            }
                        }
                    }
                }
                if (sourceCode == "auto" && input.isNotBlank()) {
                    val detectionLabel = when {
                        autoDetection?.isCodeSwitched == true -> "मिश्रित भाषा — स्रोत भाषा स्वयं चुनें"
                        autoDetection?.primaryLanguage == "ENGLISH" -> "English पहचानी गई"
                        autoDetection?.primaryLanguage == "HINDI" -> "हिन्दी पहचानी गई"
                        autoDetection?.primaryLanguage == "MARATHI" -> "मराठी पहचानी गई"
                        autoDetection?.primaryLanguage == "SANSKRIT" -> "संस्कृत पहचानी गई, लेकिन इस अनुवाद इंजन में उपलब्ध नहीं"
                        autoDetection?.primaryLanguage == "HINGLISH" -> "Hinglish / मिश्रित भाषा — स्रोत भाषा स्वयं चुनें"
                        else -> "भाषा स्पष्ट नहीं — स्रोत भाषा स्वयं चुनें"
                    }
                    Text(detectionLabel, color = colors.textSecondary, fontSize = 11.sp)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(OfflineTranslationRuntime.MAX_INPUT_CHARS); output = "" },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 7,
                    label = { Text("अनुवाद के लिए टेक्स्ट") },
                    supportingText = { Text("${input.length}/${OfflineTranslationRuntime.MAX_INPUT_CHARS}") }
                )
                NovaButton(
                    text = if (busy) "कृपया प्रतीक्षा करें…" else "ऑफ़लाइन अनुवाद करें",
                    onClick = {
                        busy = true
                        output = ""
                        scope.launch {
                            runCatching {
                                val resolvedCode = OfflineTranslationPolicy.resolveSourceCode(sourceCode, LanguageDetector.detect(input))
                                val resolvedSource = languages.first { it.code == resolvedCode }
                                require(resolvedSource != target) { "स्रोत और लक्ष्य भाषा अलग-अलग चुनें।" }
                                withContext(Dispatchers.IO) { OfflineTranslationRuntime.translate(input, resolvedSource, target) }
                            }.onSuccess {
                                output = it
                                status = "अनुवाद डिवाइस पर पूरा हुआ।"
                            }.onFailure {
                                status = it.message ?: "अनुवाद पूरा नहीं हो सका।"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && input.isNotBlank() && target in installed &&
                        (sourceCode == "auto" || (languages.firstOrNull { it.code == sourceCode }?.let { it != target && it in installed } == true)),
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.PRIMARY
                )
                if (output.isNotBlank()) {
                    if (navController.previousBackStackEntry?.destination?.route == "chat") {
                        TextButton(onClick = {
                            navController.previousBackStackEntry?.savedStateHandle?.set("translated_chat_text", output)
                            navController.popBackStack()
                        }) { Text("अनुवादित टेक्स्ट Chat में उपयोग करें", color = colors.accent) }
                    }
                    Text("परिणाम", color = colors.accent)
                    Text(output, color = colors.textPrimary)
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Shraddha AI translation", output))
                        status = "अनुवाद कॉपी किया गया।"
                    }) { Text("परिणाम कॉपी करें", color = colors.accent) }
                }
            }
        }
        NovaGlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Paired Windows PC • Offline Translation", color = colors.accent)
                Text(
                    "Hindi, English, Marathi और Sanskrit का अनुवाद Windows PC पर स्थानीय IndicTrans2 मॉडल से होगा। अनुरोध end-to-end encrypted है; PC पर अनुमति देना जरूरी है। कोई cloud translation fallback नहीं है।",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Windows PC", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { pcDeviceExpanded = true }) {
                            Text(pcDevices.firstOrNull { it.id == selectedPcId }?.name ?: "PC चुनें", color = colors.textPrimary)
                        }
                        DropdownMenu(expanded = pcDeviceExpanded, onDismissRequest = { pcDeviceExpanded = false }) {
                            pcDevices.forEach { device ->
                                DropdownMenuItem(
                                    text = { Text(device.name) },
                                    onClick = { selectedPcId = device.id; pcDeviceExpanded = false }
                                )
                            }
                        }
                    }
                    TextButton(onClick = {
                        refreshWindowsDevices()
                        pcStatus = if (pcDevices.isEmpty()) "कोई online paired Windows PC नहीं मिला।" else "Windows PC connection सूची refresh हुई।"
                    }) { Text("Refresh", color = colors.accent) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("से", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { pcSourceExpanded = true }) {
                            Text(if (pcSource == "auto") "Auto" else pcLanguageOptions.first { it.first == pcSource }.second, color = colors.textPrimary)
                        }
                        DropdownMenu(expanded = pcSourceExpanded, onDismissRequest = { pcSourceExpanded = false }) {
                            DropdownMenuItem(text = { Text("Auto पहचानें") }, onClick = { pcSource = "auto"; pcSourceExpanded = false })
                            pcLanguageOptions.forEach { (code, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { pcSource = code; pcSourceExpanded = false })
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("में", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { pcTargetExpanded = true }) {
                            Text(pcLanguageOptions.first { it.first == pcTarget }.second, color = colors.textPrimary)
                        }
                        DropdownMenu(expanded = pcTargetExpanded, onDismissRequest = { pcTargetExpanded = false }) {
                            pcLanguageOptions.filter { it.first != pcSource || pcSource == "auto" }.forEach { (code, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { pcTarget = code; pcTargetExpanded = false })
                            }
                        }
                    }
                }
                NovaButton(
                    text = "Windows PC पर Offline Translate करें",
                    onClick = {
                        runCatching {
                            val resolvedSource = if (pcSource == "auto") {
                                when (LanguageDetector.detect(input)) {
                                    "HINDI" -> "hi"
                                    "ENGLISH" -> "en"
                                    "MARATHI" -> "mr"
                                    "SANSKRIT" -> "sa"
                                    else -> throw IllegalArgumentException("Auto पहचान स्पष्ट नहीं है या text मिश्रित है। स्रोत भाषा स्वयं चुनें।")
                                }
                            } else pcSource
                            require(resolvedSource != pcTarget) { "स्रोत और लक्ष्य भाषा अलग-अलग चुनें।" }
                            val requestId = DeviceLinkManager.requestPcTranslation(selectedPcId, input, resolvedSource, pcTarget)
                                ?: throw IllegalStateException("Encrypted PC connection तैयार नहीं है। दोनों devices पर pairing और fingerprint verification जाँचें।")
                            pcStatus = "Encrypted request भेजी गई ($requestId)। Windows PC पर अनुमति दें; परिणाम Shraddha AI में आएगा।"
                        }.onFailure { pcStatus = it.message ?: "PC translation request नहीं भेजी जा सकी।" }
                    },
                    enabled = !busy && input.isNotBlank() && selectedPcId.isNotBlank() && pcDevices.any { it.id == selectedPcId },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.PRIMARY
                )
                Text(pcStatus, color = colors.textSecondary, fontSize = 11.sp)
            }
        }
        NovaGlassCard { Text(status, color = colors.textSecondary, fontSize = 12.sp) }
        Spacer(Modifier.height(8.dp))
        Text(
            "अनुवाद इंजन: Android पर Google ML Kit स्थानीय रूप से Hindi, English और Marathi के लिए; paired Windows PC पर स्थानीय IndicTrans2 Hindi, English, Marathi और Sanskrit के लिए। किसी भी मार्ग में cloud fallback नहीं है। Pawari translation community-validated model मिलने तक उपलब्ध नहीं है। कानूनी/चिकित्सा अनुवाद की विशेषज्ञ समीक्षा करें।",
            color = colors.textSecondary,
            fontSize = 11.sp
        )
    }
}
