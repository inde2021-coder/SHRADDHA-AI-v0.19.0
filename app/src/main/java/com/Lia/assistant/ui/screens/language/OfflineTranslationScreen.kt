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
import com.Lia.assistant.language.OfflineTranslationPolicy
import com.Lia.assistant.voice.LanguageDetector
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
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val languages = OfflineTranslationRuntime.Language.entries
    var sourceCode by remember { mutableStateOf("auto") }
    var target by remember { mutableStateOf(OfflineTranslationRuntime.Language.HINDI) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var targetExpanded by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (isEnglishUi) "Download the required language models first. Translation will then work offline." else "पहले अपनी भाषा के मॉडल डाउनलोड करें। उसके बाद अनुवाद बिना इंटरनेट चलेगा।") }
    var installed by remember { mutableStateOf<Set<OfflineTranslationRuntime.Language>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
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
        runCatching { refreshPacks() }
            .onFailure { status = if (isEnglishUi) "Could not read language-pack status: ${it.message ?: "unknown error"}" else "भाषा पैक स्थिति नहीं मिली: ${it.message ?: "अज्ञात त्रुटि"}" }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = { navController.popBackStack() }) { Text(if (isEnglishUi) "← Back" else "← वापस", color = colors.accent) }
        Text(if (isEnglishUi) "Offline Translation" else "ऑफ़लाइन अनुवाद", color = colors.textPrimary, fontSize = 22.sp)
        Text(if (isEnglishUi) "Translation runs on this device. If you send the result to Chat, Chat will use your usual AI provider and privacy settings." else "अनुवाद डिवाइस पर होता है। यदि आप परिणाम Chat में भेजते हैं, तो Chat आपकी सामान्य AI provider और privacy settings का उपयोग करेगा।", color = colors.textSecondary, fontSize = 12.sp)

        NovaGlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Language packs" else "भाषा पैक", color = colors.accent)
                Text(if (isEnglishUi) "Download each required language model over Wi-Fi. After download, translation for that language runs on this device." else "हर चुनी हुई भाषा का मॉडल Wi-Fi पर डाउनलोड करें। डाउनलोड पूरा होने के बाद उस भाषा का अनुवाद डिवाइस पर चलेगा।", color = colors.textSecondary, fontSize = 12.sp)
                languages.forEach { language ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(language.label, color = colors.textPrimary)
                            Text(
                                when {
                                    language in installed -> if (isEnglishUi) "Downloaded and ready" else "डाउनलोड और तैयार"
                                    else -> if (isEnglishUi) "Not downloaded" else "डाउनलोड नहीं हुआ"
                                },
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        if (language in installed) {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    status = if (isEnglishUi) "Removing ${language.label} pack…" else "${language.label} पैक हटाया जा रहा है…"
                                    runCatching { withContext(Dispatchers.IO) { OfflineTranslationRuntime.delete(language) } }
                                        .onSuccess { status = if (isEnglishUi) "${language.label} pack removed." else "${language.label} पैक हटा दिया गया।" }
                                        .onFailure { status = if (isEnglishUi) "Could not remove pack: ${it.message ?: "unknown error"}" else "पैक नहीं हट पाया: ${it.message ?: "अज्ञात त्रुटि"}" }
                                    runCatching { refreshPacks() }
                                    busy = false
                                }
                            }) { Text(if (isEnglishUi) "Remove" else "हटाएँ", color = colors.accent) }
                        } else {
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    status = if (isEnglishUi) "Downloading ${language.label} model…" else "${language.label} मॉडल डाउनलोड हो रहा है…"
                                    runCatching { withContext(Dispatchers.IO) { OfflineTranslationRuntime.download(language) } }
                                        .onSuccess { status = if (isEnglishUi) "${language.label} model downloaded." else "${language.label} मॉडल डाउनलोड हो गया।" }
                                        .onFailure { status = if (isEnglishUi) "Download failed: ${it.message ?: "unknown error"}" else "डाउनलोड विफल: ${it.message ?: "अज्ञात त्रुटि"}" }
                                    runCatching { refreshPacks() }
                                    busy = false
                                }
                            }) { Text(if (isEnglishUi) "Download" else "डाउनलोड", color = colors.accent) }
                        }
                    }
                }
            }
        }

        NovaGlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "Translate" else "अनुवाद करें", color = colors.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isEnglishUi) "From" else "से", color = colors.textSecondary, fontSize = 12.sp)
                        TextButton(onClick = { sourceExpanded = true }, enabled = !busy) {
                            Text(if (sourceCode == "auto") if (isEnglishUi) "Detect automatically" else "स्वतः पहचानें (Auto)" else languages.first { it.code == sourceCode }.label, color = colors.textPrimary)
                        }
                        DropdownMenu(expanded = sourceExpanded, onDismissRequest = { sourceExpanded = false }) {
                            DropdownMenuItem(text = { Text(if (isEnglishUi) "Detect automatically" else "स्वतः पहचानें (Auto)") }, onClick = { sourceCode = "auto"; sourceExpanded = false; output = "" })
                            languages.filter { it != target }.forEach { language ->
                                DropdownMenuItem(text = { Text(language.label) }, onClick = { sourceCode = language.code; sourceExpanded = false; output = "" })
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (isEnglishUi) "To" else "में", color = colors.textSecondary, fontSize = 12.sp)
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
                        autoDetection?.isCodeSwitched == true -> if (isEnglishUi) "Mixed language — choose the source language manually" else "मिश्रित भाषा — स्रोत भाषा स्वयं चुनें"
                        autoDetection?.primaryLanguage == "ENGLISH" -> if (isEnglishUi) "English detected" else "English पहचानी गई"
                        autoDetection?.primaryLanguage == "HINDI" -> if (isEnglishUi) "Hindi detected" else "हिन्दी पहचानी गई"
                        autoDetection?.primaryLanguage == "MARATHI" -> if (isEnglishUi) "Marathi detected" else "मराठी पहचानी गई"
                        autoDetection?.primaryLanguage == "SANSKRIT" -> if (isEnglishUi) "Sanskrit detected, but it is unavailable in this translation engine" else "संस्कृत पहचानी गई, लेकिन इस अनुवाद इंजन में उपलब्ध नहीं"
                        autoDetection?.primaryLanguage == "HINGLISH" -> if (isEnglishUi) "Hinglish / mixed language — choose the source language manually" else "Hinglish / मिश्रित भाषा — स्रोत भाषा स्वयं चुनें"
                        else -> if (isEnglishUi) "Language unclear — choose the source language manually" else "भाषा स्पष्ट नहीं — स्रोत भाषा स्वयं चुनें"
                    }
                    Text(detectionLabel, color = colors.textSecondary, fontSize = 11.sp)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(OfflineTranslationRuntime.MAX_INPUT_CHARS); output = "" },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 7,
                    label = { Text(if (isEnglishUi) "Text to translate" else "अनुवाद के लिए टेक्स्ट") },
                    supportingText = { Text("${input.length}/${OfflineTranslationRuntime.MAX_INPUT_CHARS}") }
                )
                NovaButton(
                    text = if (busy) { if (isEnglishUi) "Please wait…" else "कृपया प्रतीक्षा करें…" } else if (isEnglishUi) "Translate offline" else "ऑफ़लाइन अनुवाद करें",
                    onClick = {
                        busy = true
                        output = ""
                        scope.launch {
                            runCatching {
                                val resolvedCode = OfflineTranslationPolicy.resolveSourceCode(sourceCode, LanguageDetector.detect(input))
                                val resolvedSource = languages.first { it.code == resolvedCode }
                                require(resolvedSource != target) { if (isEnglishUi) "Choose different source and target languages." else "स्रोत और लक्ष्य भाषा अलग-अलग चुनें।" }
                                withContext(Dispatchers.IO) { OfflineTranslationRuntime.translate(input, resolvedSource, target) }
                            }.onSuccess {
                                output = it
                                status = if (isEnglishUi) "Translation completed on this device." else "अनुवाद डिवाइस पर पूरा हुआ।"
                            }.onFailure {
                                status = it.message ?: if (isEnglishUi) "Translation could not be completed." else "अनुवाद पूरा नहीं हो सका।"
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
                        }) { Text(if (isEnglishUi) "Use translated text in Chat" else "अनुवादित टेक्स्ट Chat में उपयोग करें", color = colors.accent) }
                    }
                    Text(if (isEnglishUi) "Result" else "परिणाम", color = colors.accent)
                    Text(output, color = colors.textPrimary)
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Shraddha AI translation", output))
                        status = if (isEnglishUi) "Translation copied." else "अनुवाद कॉपी किया गया।"
                    }) { Text(if (isEnglishUi) "Copy result" else "परिणाम कॉपी करें", color = colors.accent) }
                }
            }
        }
        NovaGlassCard { Text(status, color = colors.textSecondary, fontSize = 12.sp) }
        Spacer(Modifier.height(8.dp))
        Text(
            if (isEnglishUi) "Translation engine: Google ML Kit on-device translation. It is intended for general use; non-English language pairs use English as an intermediate language, so quality may vary. Have legal/medical translations reviewed by an expert. Sanskrit and Pawari are not available in this engine." else "अनुवाद इंजन: Google ML Kit on-device translation. यह सामान्य उपयोग के लिए है; गैर-अंग्रेज़ी भाषा जोड़ों में English मध्यवर्ती भाषा होती है, इसलिए गुणवत्ता बदल सकती है। कानूनी/चिकित्सा अनुवाद की विशेषज्ञ समीक्षा करें। Sanskrit और Pawari इस इंजन में उपलब्ध नहीं हैं।",
            color = colors.textSecondary,
            fontSize = 11.sp
        )
    }
}
