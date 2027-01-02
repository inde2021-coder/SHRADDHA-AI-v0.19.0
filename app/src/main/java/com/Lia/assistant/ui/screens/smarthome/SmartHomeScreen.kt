package com.Lia.assistant.ui.screens.smarthome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import `in`.shraddha.ai.brain.HomeAssistantGateway
import `in`.shraddha.ai.brain.MqttHomeAssistantBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun SmartHomeScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val gateway = remember { HomeAssistantGateway(context.applicationContext) }
    val mqtt = remember { MqttHomeAssistantBridge(context.applicationContext) }
    var mqttUrl by remember { mutableStateOf("") }
    var mqttUser by remember { mutableStateOf("") }
    var mqttPassword by remember { mutableStateOf("") }
    var mqttTopic by remember { mutableStateOf("") }
    var mqttDevice by remember { mutableStateOf("") }
    var mqttCommand by remember { mutableStateOf("ON") }
    var mqttConfirm by remember { mutableStateOf(false) }
    var mqttSubscribed by remember { mutableStateOf(false) }
    DisposableEffect(mqtt) { onDispose { mqtt.disconnect() } }
    var baseUrl by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var entities by remember { mutableStateOf(emptyList<HomeAssistantGateway.Entity>()) }
    var matterEntities by remember { mutableStateOf(emptyList<HomeAssistantGateway.Entity>()) }
    var matterDiscoveryAvailable by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<HomeAssistantGateway.Entity?>(null) }
    var pendingService by remember { mutableStateOf("") }
    var temperature by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (isEnglishUi) "Connect your Home Assistant HTTPS server. Your information is kept in encrypted storage." else "Home Assistant का HTTPS सर्वर जोड़ें। आपकी जानकारी एन्क्रिप्टेड स्टोरेज में सुरक्षित रखी जाती है।") }
    fun reportStatus(message: String) { scope.launch { status = message } }
    var busy by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    fun refresh() {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { gateway.listEntities() }
            result.onSuccess { entities = it; status = if (isEnglishUi) "Loaded ${it.size} supported devices from Home Assistant." else "Home Assistant से ${it.size} समर्थित डिवाइस लोड हुए।" }
                .onFailure { status = it.localizedMessage ?: if (isEnglishUi) "Could not load smart-home devices." else "स्मार्ट-होम डिवाइस लोड नहीं हो सके।" }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NovaTopBar(title = if (isEnglishUi) "Smart Home" else "स्मार्ट होम", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })
        NovaGlassCard {
            Text(if (isEnglishUi) "HOME ASSISTANT • SECURE CONNECTOR" else "HOME ASSISTANT • सुरक्षित कनेक्टर", color = colors.accent)
            OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "https://your-server" else "https://आपका-सर्वर") }, singleLine = true)
            OutlinedTextField(value = token, onValueChange = { token = it.take(4096) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "Paste access token" else "एक्सेस टोकन पेस्ट करें") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            NovaButton(text = if (isEnglishUi) "Save encrypted connection" else "एन्क्रिप्टेड कनेक्शन सेव करें", onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.saveConfig(baseUrl, token) }
                    result.onSuccess { token = ""; status = if (isEnglishUi) "Encrypted Home Assistant connection saved." else "Home Assistant का एन्क्रिप्टेड कनेक्शन सेव हो गया।"; refresh() }
                        .onFailure { status = it.localizedMessage ?: "Connection settings were not saved." }
                    busy = false
                }
            }, enabled = !busy && baseUrl.isNotBlank() && token.length >= 16, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Refresh devices" else "डिवाइस रीफ़्रेश करें", onClick = { refresh() }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Discover paired Matter devices" else "जोड़े गए Matter डिवाइस खोजें", onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.listMatterEntities() }
                    result.onSuccess {
                        matterEntities = it
                        matterDiscoveryAvailable = true
                        status = if (isEnglishUi) { if (it.isEmpty()) "No supported Matter entities are registered. Pair devices in Home Assistant first." else "Discovered ${it.size} commissioned Matter entities." } else { if (it.isEmpty()) "कोई समर्थित Matter entity पंजीकृत नहीं है। पहले Home Assistant में डिवाइस पेयर करें।" else "${it.size} पेयर किए गए Matter डिवाइस मिले।" }
                    }.onFailure {
                        status = it.localizedMessage ?: if (isEnglishUi) "Matter discovery failed. Check Home Assistant WebSocket access." else "Matter डिवाइस नहीं खोजे जा सके। Home Assistant WebSocket एक्सेस जाँचें।"
                    }
                    busy = false
                }
            }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            NovaButton(text = if (isEnglishUi) "Open Matter QR / code setup" else "Matter QR / कोड सेटअप खोलें", onClick = {
                navController.navigate("matter_commissioning")
            }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            Text(if (isEnglishUi) "Open the Matter QR scanner in Google Play services or enter a setup code manually. The device will then join this phone’s Android fabric. If supported, share it with another ecosystem in Android settings and discover it again in Home Assistant." else "Google Play services का Matter QR स्कैनर खोलें या मैन्युअल सेटअप कोड दर्ज करें। इसके बाद डिवाइस इस फ़ोन के Android fabric से जुड़ेगा। समर्थित होने पर Android सेटिंग्स से इसे दूसरे ecosystem के साथ साझा करें और Home Assistant में डिवाइस फिर खोजें।", color = colors.textSecondary)
            NovaButton(text = if (isEnglishUi) "Remove connection" else "कनेक्शन हटाएँ", onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.clearConfig() }
                    result.onSuccess { entities = emptyList(); matterEntities = emptyList(); matterDiscoveryAvailable = false; selected = null; status = if (isEnglishUi) "Encrypted smart-home credentials cleared." else "स्मार्ट-होम के एन्क्रिप्टेड क्रेडेंशियल मिटा दिए गए।" }
                        .onFailure { status = it.localizedMessage ?: if (isEnglishUi) "Could not clear credentials." else "क्रेडेंशियल नहीं मिटाए जा सके।" }
                }
            }, type = NovaButtonType.TEXT)
        }
        if (matterDiscoveryAvailable) {
            NovaGlassCard {
                Text(if (isEnglishUi) "Paired Matter devices" else "जोड़े गए Matter डिवाइस", color = colors.accent)
                if (matterEntities.isEmpty()) {
                    Text(if (isEnglishUi) "No supported Matter entities found. Pair a device through the Home Assistant Matter integration, then discover again." else "कोई समर्थित Matter entity नहीं मिली। Home Assistant के Matter integration से डिवाइस पेयर करके फिर खोजें।", color = colors.textSecondary)
                }
                matterEntities.forEach { entity ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(entity.name, color = colors.textPrimary)
                        Text("${entity.entityId} • ${entity.state}", color = colors.textSecondary)
                        NovaButton(text = if (isEnglishUi) "Control" else "नियंत्रित करें", onClick = { selected = entity }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                    }
                }
            }
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Supported devices" else "समर्थित डिवाइस", color = colors.accent)
            Text(if (isEnglishUi) "Add Matter devices to this phone’s Android fabric using the Google Play services QR/code flow above. Share with a supported ecosystem in Android settings and add them to the Home Assistant integration. Supported lights, switches, fans, climate controls, covers and read-only sensors will appear here." else "Matter डिवाइस को ऊपर दिए Google Play services QR/कोड से इस फ़ोन के Android fabric में जोड़ें। Android सेटिंग्स से समर्थित ecosystem के साथ साझा करके Home Assistant integration में जोड़ें। इसके बाद यहाँ समर्थित लाइट, स्विच, पंखा, क्लाइमेट, कवर और केवल-पढ़ने योग्य सेंसर दिखेंगे।", color = colors.textSecondary)
            if (entities.isEmpty()) Text(if (isEnglishUi) "No devices loaded. Connect and refresh." else "कोई डिवाइस लोड नहीं है। कनेक्ट करके रीफ़्रेश करें।", color = colors.textSecondary)
            entities.forEach { entity ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entity.name, color = colors.textPrimary)
                    val reading = entity.state + if (entity.unit.isNotBlank()) " ${entity.unit}" else ""
                    Text("${entity.entityId} • $reading", color = colors.textSecondary)
                    if (entity.deviceClass.isNotBlank()) {
                        Text(entity.deviceClass.replace('_', ' '), color = colors.textSecondary)
                    }
                    NovaButton(text = if (isEnglishUi) { if (selected?.entityId == entity.entityId) "Selected" else if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "Control" else "Details" } else if (selected?.entityId == entity.entityId) "चयनित" else if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "नियंत्रित करें" else "विवरण", onClick = { selected = entity }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                }
            }
        }
        selected?.let { entity ->
            NovaGlassCard {
                Text((if (isEnglishUi) { if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "Controls" else "Sensor details" } else if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "नियंत्रित करें" else "सेंसर विवरण") + " • ${entity.name}", color = colors.accent)
                when (entity.domain) {
                    "light", "switch", "fan" -> listOf("turn_on", "turn_off", "toggle").forEach { service ->
                        NovaButton(text = when (service) { "turn_on" -> if (isEnglishUi) "Turn on" else "चालू करें"; "turn_off" -> if (isEnglishUi) "Turn off" else "बंद करें"; "toggle" -> if (isEnglishUi) "Toggle" else "टॉगल करें"; "open_cover" -> if (isEnglishUi) "Open" else "खोलें"; "close_cover" -> if (isEnglishUi) "Close" else "बंद करें"; else -> if (isEnglishUi) "Stop" else "रोकें" }, onClick = { pendingService = service; showConfirm = true }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                    }
                    "cover" -> listOf("open_cover", "close_cover", "stop_cover").forEach { service ->
                        NovaButton(text = service.replace('_', ' ').uppercase(), onClick = { pendingService = service; showConfirm = true }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                    }
                    "climate" -> {
                        OutlinedTextField(value = temperature, onValueChange = { temperature = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) }, placeholder = { Text(if (isEnglishUi) "Temperature °C (16–30)" else "तापमान °C (16–30)") })
                        NovaButton(text = if (isEnglishUi) "Set temperature" else "तापमान सेट करें", onClick = { val value = temperature.toDoubleOrNull(); if (value == null || value !in 16.0..30.0) status = if (isEnglishUi) "Enter a temperature between 16 and 30 °C." else "तापमान 16–30 °C के बीच दर्ज करें।" else { pendingService = "set_temperature"; showConfirm = true } }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Text(if (isEnglishUi) "Read-only sensor • You can view it, but Shraddha AI cannot control it." else "केवल पढ़ने योग्य सेंसर • इसे देखा जा सकता है, लेकिन Shraddha AI से नियंत्रित नहीं किया जा सकता।", color = colors.textSecondary)
                }
            }
        }
        NovaGlassCard {
            Text(if (isEnglishUi) "Local MQTT • TLS broker" else "लोकल MQTT • TLS ब्रोकर", color = colors.accent)
            Text(if (isEnglishUi) "Optional local-network broker connector. The broker must support TLS (ssl://host:8883) and the defined topic contract." else "वैकल्पिक लोकल नेटवर्क ब्रोकर कनेक्टर। ब्रोकर पर TLS (ssl://host:8883) और तय topic contract उपलब्ध होना चाहिए।", color = colors.textSecondary)
            OutlinedTextField(value = mqttUrl, onValueChange = { mqttUrl = it.take(300) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("TLS broker URL • ssl://host:8883") }, singleLine = true)
            OutlinedTextField(value = mqttUser, onValueChange = { mqttUser = it.take(128) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "MQTT username" else "MQTT यूज़रनेम") }, singleLine = true)
            OutlinedTextField(value = mqttPassword, onValueChange = { mqttPassword = it.take(512) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "MQTT password" else "MQTT पासवर्ड") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(value = mqttTopic, onValueChange = { mqttTopic = it.take(120) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "Base topic" else "बेस topic") }, singleLine = true)
            NovaButton(text = if (isEnglishUi) "Save MQTT settings" else "MQTT सेटिंग्स सेव करें", onClick = {
                val saved = mqtt.saveConfig(mqttUrl, mqttUser, mqttPassword, mqttTopic)
                saved.onSuccess { mqttPassword = ""; status = "MQTT credentials saved in encrypted storage." }
                    .onFailure { status = it.localizedMessage ?: "MQTT settings invalid." }
            }, modifier = Modifier.fillMaxWidth(), enabled = mqttPassword.length >= 8)
            NovaButton(text = if (isEnglishUi) "Connect and subscribe" else "कनेक्ट करें और सब्सक्राइब करें", onClick = {
                mqttSubscribed = false
                mqtt.connect { message ->
                    scope.launch {
                        status = message
                        if (message.contains("disconnected", ignoreCase = true)) mqttSubscribed = false
                        if (!mqttSubscribed && (message.contains("connected", ignoreCase = true) || message.contains("established", ignoreCase = true))) {
                            mqttSubscribed = true
                            mqtt.subscribeStateTopics { reportStatus(it) }.onFailure { reportStatus(it.localizedMessage ?: "MQTT subscription failed.") }
                        }
                    }
                }.onFailure { reportStatus(it.localizedMessage ?: "MQTT connection failed.") }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            OutlinedTextField(value = mqttDevice, onValueChange = { mqttDevice = it.take(48) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "Device ID" else "डिवाइस ID") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(text = "ON", onClick = { mqttCommand = "ON"; mqttConfirm = true }, modifier = Modifier.weight(1f), enabled = mqttDevice.isNotBlank())
                NovaButton(text = "OFF", onClick = { mqttCommand = "OFF"; mqttConfirm = true }, modifier = Modifier.weight(1f), enabled = mqttDevice.isNotBlank(), type = NovaButtonType.SECONDARY)
            }
            NovaButton(text = if (isEnglishUi) "Clear MQTT settings" else "MQTT सेटिंग्स मिटाएँ", onClick = {
                mqtt.clearConfig().onSuccess { status = "MQTT settings cleared." }.onFailure { status = it.localizedMessage ?: "Could not clear MQTT settings." }
            }, type = NovaButtonType.TEXT)
        }
        NovaGlassCard { Text(status, color = colors.textSecondary) }
        Text(if (isEnglishUi) "Matter QR commissioning uses Google Play services and this phone’s Android fabric. Sharing with Google Home or Home Assistant is a separate multi-admin/integration step. Every device-control action requires explicit confirmation and an allowlisted service." else "Matter QR कमीशनिंग Google Play services और फ़ोन के Android फ़ैब्रिक का उपयोग करती है। Google Home या Home Assistant में साझा करना अलग multi-admin/integration चरण है। डिवाइस नियंत्रण की हर कार्रवाई के लिए स्पष्ट पुष्टि और allowlisted service आवश्यक है।", color = colors.textSecondary)
    }
    if (mqttConfirm) {
        AlertDialog(onDismissRequest = { mqttConfirm = false }, title = { Text(if (isEnglishUi) "Confirm MQTT command" else "MQTT कमांड की पुष्टि करें") },
            text = { Text(if (isEnglishUi) "Send $mqttCommand to $mqttTopic/$mqttDevice/set? This will send a real command to your local broker." else "क्या $mqttCommand को $mqttTopic/$mqttDevice/set पर भेजना है? इससे आपके लोकल broker को वास्तविक कमांड भेजी जाएगी।") },
            confirmButton = { NovaButton(text = if (isEnglishUi) "Send" else "भेजें", onClick = {
                mqttConfirm = false
                mqtt.publishCommand(mqttDevice, mqttCommand, true) { reportStatus(it) }
                    .onFailure { status = it.localizedMessage ?: "MQTT publish failed." }
            }) },
            dismissButton = { NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", onClick = { mqttConfirm = false }, type = NovaButtonType.TEXT) })
    }
    if (showConfirm) {
        AlertDialog(onDismissRequest = { showConfirm = false }, title = { Text(if (isEnglishUi) "Confirm smart-home action" else "स्मार्ट-होम कार्रवाई की पुष्टि करें") },
            text = { Text(if (isEnglishUi) "Run $pendingService on ${selected?.entityId}? This will send a real command to your smart home." else "क्या ${selected?.entityId} पर $pendingService चलाना है? इससे आपके स्मार्ट होम को वास्तविक कमांड भेजी जाएगी।") },
            confirmButton = { NovaButton(text = if (isEnglishUi) "Confirm" else "पुष्टि करें", onClick = {
                val target = selected
                showConfirm = false
                if (target != null) {
                    busy = true
                    scope.launch {
                        val temp = if (pendingService == "set_temperature") temperature.toDoubleOrNull() else null
                        val result = withContext(Dispatchers.IO) { gateway.callService(true, target.entityId, pendingService, temp) }
                        result.onSuccess { status = it; refresh() }.onFailure { status = it.localizedMessage ?: "Smart-home command failed." }
                        busy = false
                    }
                }
            }) },
            dismissButton = { NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", onClick = { showConfirm = false }, type = NovaButtonType.TEXT) })
    }
}
