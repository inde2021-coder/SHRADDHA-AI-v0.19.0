package com.Lia.assistant.ui.screens.language

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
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
            .onFailure { status = "भाषा पैक स्थिति नहीं मिली: ${it.message ?: "अज्ञात त्रुटि"}" }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding()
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
        NovaGlassCard { Text(status, color = colors.textSecondary, fontSize = 12.sp) }
        Spacer(Modifier.height(8.dp))
        Text(
            "अनुवाद इंजन: Google ML Kit on-device translation. यह सामान्य उपयोग के लिए है; गैर-अंग्रेज़ी भाषा जोड़ों में English मध्यवर्ती भाषा होती है, इसलिए गुणवत्ता बदल सकती है। कानूनी/चिकित्सा अनुवाद की विशेषज्ञ समीक्षा करें। Sanskrit और Pawari इस इंजन में उपलब्ध नहीं हैं।",
            color = colors.textSecondary,
            fontSize = 11.sp
        )
    }
}
