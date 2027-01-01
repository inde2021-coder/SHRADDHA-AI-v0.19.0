package com.Lia.assistant.ui.screens.expert

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.future.ExpertProjectLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.navigationBarsPadding

private val EXPERT_PROVIDERS = listOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
private val EXPERT_DOMAINS = listOf(
    "electronics", "electrical", "mechanical", "medical", "agriculture",
    "civil", "law", "repair", "creator", "general"
)
private val EXPERT_MODES = listOf("learn", "solve", "design", "diagnose", "exam", "create")

private fun apiProviderKey(label: String): String = when (label.uppercase()) {
    "CLAUDE" -> "anthropic"
    else -> label.lowercase()
}

private fun studioWorkspaceKey(domain: String): String = when (domain) {
    "medical" -> "medical_education"
    "civil" -> "civil_building"
    "general" -> "research"
    else -> domain
}

private fun expertDomainLabel(domain: String, isEnglishUi: Boolean): String = if (isEnglishUi) when (domain) {
    "electronics" -> "Electronics"
    "electrical" -> "Electrical"
    "mechanical" -> "Mechanical"
    "medical" -> "Medical"
    "agriculture" -> "Agriculture"
    "civil" -> "Civil engineering"
    "law" -> "Law"
    "repair" -> "Repair"
    "creator" -> "Creator"
    else -> "General"
} else when (domain) {
    "electronics" -> "इलेक्ट्रॉनिक्स"
    "electrical" -> "इलेक्ट्रिकल"
    "mechanical" -> "मैकेनिकल"
    "medical" -> "चिकित्सा"
    "agriculture" -> "कृषि"
    "civil" -> "सिविल इंजीनियरिंग"
    "law" -> "कानून"
    "repair" -> "रिपेयर"
    "creator" -> "क्रिएटर"
    else -> "सामान्य"
}

private fun expertModeLabel(mode: String, isEnglishUi: Boolean): String = if (isEnglishUi) when (mode) {
    "learn" -> "Learn"
    "solve" -> "Solve"
    "design" -> "Design"
    "diagnose" -> "Diagnose"
    "exam" -> "Exam"
    else -> "Create"
} else when (mode) {
    "learn" -> "सीखें"
    "solve" -> "समाधान"
    "design" -> "डिज़ाइन"
    "diagnose" -> "जाँच"
    "exam" -> "परीक्षा"
    else -> "बनाएँ"
}

private fun studioTaskKey(mode: String): String = when (mode) {
    "learn" -> "teach"
    "exam" -> "quiz"
    else -> mode
}

private fun formatExpertResponse(raw: String, isEnglishUi: Boolean): String {
    val json = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return raw
    val answer = json.optString("answer")
    if (answer.isNotBlank()) return answer
    val results = json.optJSONArray("results") ?: return raw
    return (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        val providerName = item.optString("provider").uppercase()
        val content = item.optString("answer").ifBlank { item.optString("error", if (isEnglishUi) "No result returned." else "कोई परिणाम नहीं मिला।") }
        "### $providerName\n$content"
    }.joinToString("\n\n").ifBlank { raw }
}

@Composable
private fun EngineeringExportPanel() {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    var plateWidth by remember { mutableStateOf("") }
    var plateHeight by remember { mutableStateOf("") }
    var plateThickness by remember { mutableStateOf("") }
    var holeDiameter by remember { mutableStateOf("") }
    var edgeOffset by remember { mutableStateOf("") }
    var boardWidth by remember { mutableStateOf("") }
    var boardHeight by remember { mutableStateOf("") }
    var ledCount by remember { mutableStateOf("") }
    var pendingScad by remember { mutableStateOf("") }
    var pendingDxf by remember { mutableStateOf("") }
    var pendingCsv by remember { mutableStateOf("") }
    var exportStatus by remember { mutableStateOf(if (isEnglishUi) "Export project files to your device. Check all dimensions before fabrication." else "प्रोजेक्ट फ़ाइलें डिवाइस पर एक्सपोर्ट करें। निर्माण से पहले सभी माप जाँचें।") }

    val scadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(pendingScad.toByteArray(Charsets.UTF_8)) }
                    ?: error(if (isEnglishUi) "Could not open the selected file destination." else "चुनी गई जगह पर फ़ाइल नहीं खुल सकी।")
            }
            exportStatus = result.fold({ if (isEnglishUi) "OpenSCAD file saved successfully." else "OpenSCAD फ़ाइल सफलतापूर्वक सेव हुई।" }, { if (isEnglishUi) "SCAD export failed: ${it.message}" else "SCAD एक्सपोर्ट विफल: ${it.message}" })
        }
    }
    val dxfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/dxf")) { uri ->
        if (uri != null) {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(pendingDxf.toByteArray(Charsets.UTF_8)) }
                    ?: error(if (isEnglishUi) "Could not open the selected file destination." else "चुनी गई जगह पर फ़ाइल नहीं खुल सकी।")
            }
            exportStatus = result.fold({ if (isEnglishUi) "DXF outline saved. Measurement unit: millimeters." else "DXF आउटलाइन सेव हुई। माप की इकाई: मिलीमीटर।" }, { if (isEnglishUi) "DXF export failed: ${it.message}" else "DXF एक्सपोर्ट विफल: ${it.message}" })
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(pendingCsv.toByteArray(Charsets.UTF_8)) }
                    ?: error(if (isEnglishUi) "Could not open the selected file destination." else "चुनी गई जगह पर फ़ाइल नहीं खुल सकी।")
            }
            exportStatus = result.fold({ if (isEnglishUi) "KiCad placement CSV saved successfully." else "KiCad प्लेसमेंट CSV सफलतापूर्वक सेव हुई।" }, { if (isEnglishUi) "CSV export failed: ${it.message}" else "CSV एक्सपोर्ट विफल: ${it.message}" })
        }
    }

    NovaGlassCard {
        Text(if (isEnglishUi) "Engineering File Export" else "इंजीनियरिंग फ़ाइल एक्सपोर्ट", color = LocalNovaColors.current.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(if (isEnglishUi) "Create editable files and open them in OpenSCAD or KiCad. These are preliminary designs, not certified manufacturing drawings." else "एडिट की जा सकने वाली फ़ाइलें बनाएँ और OpenSCAD या KiCad में खोलें। ये शुरुआती डिज़ाइन हैं, प्रमाणित निर्माण ड्रॉइंग नहीं।", color = LocalNovaColors.current.textSecondary, fontSize = 12.sp)
        Text(if (isEnglishUi) "Parametric OpenSCAD Mounting Plate (mm)" else "पैरामीट्रिक OpenSCAD माउंटिंग प्लेट (mm)", color = LocalNovaColors.current.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NovaTextField(value = plateWidth, onValueChange = { plateWidth = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Width" else "चौड़ाई", singleLine = true)
            NovaTextField(value = plateHeight, onValueChange = { plateHeight = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Height" else "ऊँचाई", singleLine = true)
            NovaTextField(value = plateThickness, onValueChange = { plateThickness = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Thickness" else "मोटाई", singleLine = true)
            NovaTextField(value = holeDiameter, onValueChange = { holeDiameter = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Hole diameter" else "छेद का व्यास", singleLine = true)
            NovaTextField(value = edgeOffset, onValueChange = { edgeOffset = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Edge offset" else "किनारे से दूरी", singleLine = true)
        }
        NovaButton(text = if (isEnglishUi) "Export .SCAD" else ".SCAD एक्सपोर्ट करें", onClick = {
            val result = EngineeringExports.openScadMountingPlate(
                plateWidth.toDoubleOrNull() ?: Double.NaN,
                plateHeight.toDoubleOrNull() ?: Double.NaN,
                plateThickness.toDoubleOrNull() ?: Double.NaN,
                holeDiameter.toDoubleOrNull() ?: Double.NaN,
                edgeOffset.toDoubleOrNull() ?: Double.NaN
            )
            result.onSuccess { pendingScad = it; scadLauncher.launch("shraddha-mounting-plate.scad") }
                .onFailure { exportStatus = if (isEnglishUi) "SCAD export stopped: ${it.message}" else "SCAD एक्सपोर्ट रोका गया: ${it.message}" }
        }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)

        NovaButton(text = if (isEnglishUi) "Export 2D .DXF" else "2D .DXF एक्सपोर्ट करें", onClick = {
            val result = EngineeringExports.dxfMountingPlate(
                plateWidth.toDoubleOrNull() ?: Double.NaN,
                plateHeight.toDoubleOrNull() ?: Double.NaN,
                plateThickness.toDoubleOrNull() ?: Double.NaN,
                holeDiameter.toDoubleOrNull() ?: Double.NaN,
                edgeOffset.toDoubleOrNull() ?: Double.NaN
            )
            result.onSuccess { pendingDxf = it; dxfLauncher.launch("shraddha-mounting-plate.dxf") }
                .onFailure { exportStatus = if (isEnglishUi) "DXF export stopped: ${it.message}" else "DXF एक्सपोर्ट रोका गया: ${it.message}" }
        }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)

        Text(if (isEnglishUi) "KiCad Component Placement CSV" else "KiCad कंपोनेंट प्लेसमेंट CSV", color = LocalNovaColors.current.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NovaTextField(value = boardWidth, onValueChange = { boardWidth = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Board width" else "बोर्ड की चौड़ाई", singleLine = true)
            NovaTextField(value = boardHeight, onValueChange = { boardHeight = it.take(12) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Board height" else "बोर्ड की ऊँचाई", singleLine = true)
            NovaTextField(value = ledCount, onValueChange = { ledCount = it.take(3) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Number of LEDs" else "LED की संख्या", singleLine = true)
        }
        NovaButton(text = if (isEnglishUi) "Export KiCad .CSV" else "KiCad .CSV एक्सपोर्ट करें", onClick = {
            val result = EngineeringExports.kicadPlacementCsv(
                boardWidth.toDoubleOrNull() ?: Double.NaN,
                boardHeight.toDoubleOrNull() ?: Double.NaN,
                ledCount.toIntOrNull() ?: -1
            )
            result.onSuccess { pendingCsv = it; csvLauncher.launch("shraddha-kicad-placement.csv") }
                .onFailure { exportStatus = if (isEnglishUi) "CSV export stopped: ${it.message}" else "CSV एक्सपोर्ट रोका गया: ${it.message}" }
        }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
        Text(exportStatus, color = LocalNovaColors.current.textSecondary, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpertStudioScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()
    var gatewayConfigured by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf("GEMINI") }
    var compareSelection by remember { mutableStateOf(setOf("GEMINI", "OPENAI")) }
    var domain by remember { mutableStateOf("general") }
    var mode by remember { mutableStateOf("learn") }
    var question by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var library by remember { mutableStateOf(emptyList<ExpertProjectLibrary.Entry>()) }
    var expandedEntry by remember { mutableStateOf<ExpertProjectLibrary.Entry?>(null) }

    LaunchedEffect(Unit) {
        val initialization = withContext(Dispatchers.IO) {
            val configured = runCatching { VoiceGatewaySettings.isConfigured(context) }
            val savedLibrary = runCatching { ExpertProjectLibrary(context).load().getOrThrow() }
            val preferred = runCatching {
                NovaPreferences.getString(context, NovaPreferences.Keys.AI_PROVIDER, "GEMINI").trim().uppercase()
            }.getOrDefault("GEMINI")
            Triple(configured, savedLibrary, preferred)
        }
        gatewayConfigured = initialization.first.getOrDefault(false)
        library = initialization.second.getOrDefault(emptyList())
        provider = initialization.third.takeIf { it in EXPERT_PROVIDERS } ?: EXPERT_PROVIDERS.first()
        val initializationError = initialization.first.exceptionOrNull() ?: initialization.second.exceptionOrNull()
        if (initializationError != null) {
            status = if (isEnglishUi) "Studio opened in safe mode: ${initializationError.localizedMessage ?: "local settings could not be loaded"}. Retry after checking Settings." else "Studio सुरक्षित मोड में खुला: ${initializationError.localizedMessage ?: "स्थानीय सेटिंग्स लोड नहीं हो सकीं"}। Settings जाँचकर फिर प्रयास करें।"
        }
    }

    fun saveResult(title: String, content: String, workspace: String, task: String, usedProvider: String) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                ExpertProjectLibrary(context).save(title, content, workspace, task, usedProvider)
            }
            mainHandler.post {
                saved.onSuccess { library = it; status = if (isEnglishUi) "Result saved in the encrypted expert project library." else "परिणाम एन्क्रिप्टेड विशेषज्ञ प्रोजेक्ट लाइब्रेरी में सेव हो गया।" }
                    .onFailure { status = "Result received, but secure library save failed: ${it.message}" }
            }
        }
    }

    fun runExpert() {
        if (!gatewayConfigured) {
            status = if (isEnglishUi) "Configure the secure backend URL and gateway token in Settings." else "सेटिंग्स में सुरक्षित बैकएंड URL और गेटवे टोकन कॉन्फ़िगर करें।"
            return
        }
        if (question.isBlank()) {
            status = if (isEnglishUi) "Enter your question or task first." else "पहले अपना सवाल या कार्य लिखें।"
            return
        }
        if (isBusy) return
        isBusy = true
        response = ""
        status = if (isEnglishUi) "Sending request to the configured expert API…" else "कॉन्फ़िगर किए गए विशेषज्ञ API को अनुरोध भेजा जा रहा है…"
        val config = VoiceGatewaySettings.get(context)
        DeviceLinkManager.expertAssist(
            config.baseUrl, config.gatewayToken, apiProviderKey(provider), domain, mode, question.trim()
        ) { result ->
            result.onSuccess { rawAnswer ->
                val answer = formatExpertResponse(rawAnswer, isEnglishUi)
                mainHandler.post {
                    response = answer
                    status = if (isEnglishUi) "Received an expert response from the configured backend." else "कॉन्फ़िगर किए गए बैकएंड से विशेषज्ञ का जवाब मिला।"
                    isBusy = false
                }
                saveResult(question.trim().take(80).ifBlank { "Expert result" }, answer, domain, mode, provider)
            }.onFailure { error ->
                mainHandler.post {
                    status = error.message ?: "Expert API request failed."
                    isBusy = false
                }
            }
        }
    }

    fun runStudio() {
        if (!gatewayConfigured) {
            status = if (isEnglishUi) "Configure the secure backend URL and gateway token in Settings." else "सेटिंग्स में सुरक्षित बैकएंड URL और गेटवे टोकन कॉन्फ़िगर करें।"
            return
        }
        if (question.isBlank()) {
            status = if (isEnglishUi) "Enter the project description first." else "पहले प्रोजेक्ट का विवरण लिखें।"
            return
        }
        if (isBusy) return
        isBusy = true
        response = ""
        status = if (isEnglishUi) "Studio task is running…" else "स्टूडियो कार्य चल रहा है…"
        val config = VoiceGatewaySettings.get(context)
        DeviceLinkManager.studioWork(
            config.baseUrl, config.gatewayToken, apiProviderKey(provider), studioWorkspaceKey(domain), studioTaskKey(mode), question.trim()
        ) { result ->
            result.onSuccess { rawAnswer ->
                val answer = formatExpertResponse(rawAnswer, isEnglishUi)
                mainHandler.post {
                    response = answer
                    status = if (isEnglishUi) "Received the Studio result from the configured backend." else "कॉन्फ़िगर किए गए बैकएंड से Studio परिणाम मिला।"
                    isBusy = false
                }
                saveResult(question.trim().take(80).ifBlank { "Studio result" }, answer, studioWorkspaceKey(domain), studioTaskKey(mode), provider)
            }.onFailure { error ->
                mainHandler.post {
                    status = error.message ?: "Studio API request failed."
                    isBusy = false
                }
            }
        }
    }

    fun compareSelectedProviders() {
        if (!gatewayConfigured) {
            status = if (isEnglishUi) "Configure the secure backend URL and gateway token in Settings." else "सेटिंग्स में सुरक्षित बैकएंड URL और गेटवे टोकन कॉन्फ़िगर करें।"
            return
        }
        if (question.isBlank() || compareSelection.size < 2) {
            status = if (isEnglishUi) "Select at least two providers and enter a question to compare." else "तुलना के लिए कम से कम दो प्रदाता चुनें और सवाल लिखें।"
            return
        }
        if (isBusy) return
        isBusy = true
        response = ""
        status = if (isEnglishUi) "Comparing the selected providers…" else "चुने गए प्रदाताओं की तुलना की जा रही है…"
        val config = VoiceGatewaySettings.get(context)
        DeviceLinkManager.compareProviders(
            config.baseUrl, config.gatewayToken, compareSelection.sorted().map(::apiProviderKey), question.trim()
        ) { result ->
            result.onSuccess { rawAnswer ->
                val answer = formatExpertResponse(rawAnswer, isEnglishUi)
                mainHandler.post {
                    response = answer
                    status = if (isEnglishUi) "Provider comparison results received." else "प्रदाताओं की तुलना का परिणाम मिल गया।"
                    isBusy = false
                }
                saveResult(question.trim().take(80).ifBlank { "Provider comparison" }, answer, "comparison", "compare", compareSelection.sorted().joinToString(","))
            }.onFailure { error ->
                mainHandler.post {
                    status = error.message ?: "Provider comparison failed."
                    isBusy = false
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = if (isEnglishUi) "Expert Studio" else "विशेषज्ञ स्टूडियो",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = colors.accent)
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(if (isEnglishUi) "Expert Courses • Repair • Creator Studio" else "विशेषज्ञ कोर्स • रिपेयर • क्रिएटर स्टूडियो", color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (isEnglishUi) "Live backend requests • Encrypted local project library" else "वास्तविक बैकएंड अनुरोध • एन्क्रिप्टेड स्थानीय प्रोजेक्ट लाइब्रेरी", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (gatewayConfigured) { if (isEnglishUi) "● Secure backend ready" else "● सुरक्षित बैकएंड तैयार" } else { if (isEnglishUi) "● Backend not configured" else "● बैकएंड कॉन्फ़िगर नहीं है" },
                    color = if (gatewayConfigured) Color(0xFF58D6A5) else Color(0xFFFFB86B),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = {
                        scope.launch {
                            gatewayConfigured = withContext(Dispatchers.IO) { VoiceGatewaySettings.isConfigured(context) }
                        }
                    }
                ) { Text(if (isEnglishUi) "Refresh" else "रीफ़्रेश करें") }
            }
            if (!gatewayConfigured) {
                Text(
                    if (isEnglishUi) "Add the HTTPS backend URL and gateway token in Settings to use Expert requests." else "Expert अनुरोधों के लिए HTTPS backend URL और gateway token सेटिंग्स में जोड़ें।",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
                NovaButton(if (isEnglishUi) "Configure in Settings" else "सेटिंग्स में कॉन्फ़िगर करें", onClick = { navController.navigate("settings") }, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            }
            NovaButton(
                text = if (isEnglishUi) "Open Engineering Workbench" else "इंजीनियरिंग वर्कबेंच खोलें",
                onClick = { navController.navigate("engineering_workbench") },
                type = NovaButtonType.SECONDARY,
                modifier = Modifier.fillMaxWidth()
            )
        }

        EngineeringExportPanel()

        NovaGlassCard {
            Text(if (isEnglishUi) "AI Providers" else "AI प्रदाता", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EXPERT_PROVIDERS.take(3).forEach { item ->
                    FilterChip(selected = provider == item, onClick = { provider = item }, label = { Text(expertModeLabel(item, isEnglishUi)) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EXPERT_PROVIDERS.drop(3).forEach { item ->
                    FilterChip(selected = provider == item, onClick = { provider = item }, label = { Text(expertModeLabel(item, isEnglishUi)) })
                }
            }
            Text(if (isEnglishUi) "The selected provider must also be enabled on the secure backend." else "चुने गए प्रदाता को सुरक्षित बैकएंड पर भी सक्षम करना होगा।", color = colors.textTertiary, fontSize = 12.sp)
            Text(if (isEnglishUi) "Medical responses are for education only; legal responses are general information; engineering/civil designs are conceptual and are not professional certification." else "चिकित्सा संबंधी उत्तर केवल शिक्षा के लिए हैं; कानूनी उत्तर सामान्य जानकारी हैं; इंजीनियरिंग/सिविल डिज़ाइन केवल अवधारणात्मक हैं, पेशेवर प्रमाणन नहीं।", color = colors.textSecondary, fontSize = 12.sp)
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Expert Domain" else "विशेषज्ञ क्षेत्र", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            EXPERT_DOMAINS.chunked(2).forEach { row ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { item ->
                        FilterChip(
                            selected = domain == item,
                            onClick = { domain = item },
                            label = { Text(expertDomainLabel(item, isEnglishUi), fontSize = 12.sp) }
                        )
                    }
                }
            }
            Text(if (isEnglishUi) "Task Mode" else "कार्य मोड", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EXPERT_MODES.take(3).forEach { item ->
                    FilterChip(selected = mode == item, onClick = { mode = item }, label = { Text(expertModeLabel(item, isEnglishUi)) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EXPERT_MODES.drop(3).forEach { item ->
                    FilterChip(selected = mode == item, onClick = { mode = item }, label = { Text(expertModeLabel(item, isEnglishUi)) })
                }
            }
            NovaTextField(
                value = question,
                onValueChange = { question = it.take(16_000) },
                modifier = Modifier.fillMaxWidth().height(150.dp),
                placeholder = if (isEnglishUi) "Enter your question, project description, or problem…" else "अपना सवाल, प्रोजेक्ट विवरण या समस्या का वर्णन लिखें…",
                singleLine = false
            )
            Text("${question.length}/16000", color = colors.textTertiary, fontSize = 12.sp)
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Start Expert Task" else "विशेषज्ञ कार्य शुरू करें", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(
                    text = if (isBusy) { if (isEnglishUi) "Working…" else "काम जारी…" } else { if (isEnglishUi) "Expert Help" else "विशेषज्ञ सहायता" },
                    onClick = { runExpert() },
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy && gatewayConfigured
                )
                NovaButton(
                    text = if (isEnglishUi) "Studio Task" else "स्टूडियो कार्य",
                    onClick = { runStudio() },
                    modifier = Modifier.weight(1f),
                    enabled = !isBusy && gatewayConfigured,
                    type = NovaButtonType.SECONDARY
                )
            }
            Text(if (isEnglishUi) "Compare Providers (up to 3)" else "प्रदाताओं की तुलना करें (अधिकतम 3)", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            EXPERT_PROVIDERS.chunked(2).forEach { row ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { item ->
                        FilterChip(
                            selected = item in compareSelection,
                            onClick = {
                                compareSelection = when {
                                    item in compareSelection -> compareSelection - item
                                    compareSelection.size < 3 -> compareSelection + item
                                    else -> {
                                        status = if (isEnglishUi) "You can compare up to three providers in one request." else "एक अनुरोध में अधिकतम तीन प्रदाताओं की तुलना की जा सकती है।"
                                        compareSelection
                                    }
                                }
                            },
                            label = { Text(item, fontSize = 12.sp) }
                        )
                    }
                }
            }
            NovaButton(
                text = if (isEnglishUi) "Compare Selected Providers" else "चुने गए प्रदाताओं की तुलना करें",
                onClick = { compareSelectedProviders() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy && gatewayConfigured && compareSelection.size >= 2,
                type = NovaButtonType.SECONDARY
            )
        }

        if (status.isNotBlank()) {
            NovaGlassCard {
                Text(status, color = colors.textSecondary, fontSize = 12.sp)
            }
        }

        if (response.isNotBlank()) {
            NovaGlassCard {
                Text(if (isEnglishUi) "Latest Result" else "नवीनतम परिणाम", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(response, color = colors.textPrimary, fontSize = 12.sp)
                Text(if (isEnglishUi) "When saved to the secure library, this result is stored locally." else "सुरक्षित लाइब्रेरी में सेव होने पर परिणाम स्थानीय रूप से सुरक्षित रहेगा।", color = colors.textTertiary, fontSize = 12.sp)
            }
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Encrypted Project Library" else "एन्क्रिप्टेड प्रोजेक्ट लाइब्रेरी", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            if (library.isEmpty()) {
                Text(if (isEnglishUi) "No Expert Studio results have been saved yet." else "अभी तक कोई विशेषज्ञ स्टूडियो परिणाम सेव नहीं है।", color = colors.textSecondary, fontSize = 12.sp)
            } else {
                library.forEach { entry ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                        Text(entry.title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("${entry.workspace} • ${entry.task} • ${entry.provider}", color = colors.textTertiary, fontSize = 12.sp)
                        Text(entry.content, color = colors.textSecondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { expandedEntry = entry }) { Text(if (isEnglishUi) "Open" else "खोलें") }
                            TextButton(onClick = {
                                scope.launch {
                                    val updated = withContext(Dispatchers.IO) { ExpertProjectLibrary(context).delete(entry.id) }
                                    updated.onSuccess { library = it }.onFailure { status = it.message ?: if (isEnglishUi) "Could not delete the saved result." else "सेव किया गया परिणाम हटाया नहीं जा सका।" }
                                }
                            }) { Text(if (isEnglishUi) "Delete" else "हटाएँ") }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    expandedEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { expandedEntry = null },
            title = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(entry.content, color = LocalNovaColors.current.textPrimary)
                }
            },
            confirmButton = { TextButton(onClick = { expandedEntry = null }) { Text(if (isEnglishUi) "Close" else "बंद करें") } }
        )
    }
}
