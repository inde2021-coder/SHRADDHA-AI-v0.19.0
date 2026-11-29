package com.Lia.assistant.ui.screens.smarthome

import androidx.activity.result.IntentSenderRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.home.matter.Matter
import com.google.android.gms.home.matter.commissioning.CommissioningRequest
import com.google.android.gms.home.matter.commissioning.CommissioningResult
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

@Composable
fun SmartHomeScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    val gateway = remember { HomeAssistantGateway(context.applicationContext) }
    val mqtt = remember { MqttHomeAssistantBridge(context.applicationContext) }
    var mqttUrl by remember { mutableStateOf("") }
    var mqttUser by remember { mutableStateOf("") }
    var mqttPassword by remember { mutableStateOf("") }
    var mqttTopic by remember { mutableStateOf("homeassistant") }
    var mqttDevice by remember { mutableStateOf("living_room_light") }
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
    var temperature by remember { mutableStateOf("24") }
    var status by remember { mutableStateOf("Connect a Home Assistant HTTPS endpoint. Credentials are stored in the encrypted feature vault.") }
    fun reportStatus(message: String) { scope.launch { status = message } }
    var busy by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    val matterCommissioningLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        runCatching { CommissioningResult.fromIntentSenderResult(result.resultCode, result.data) }
            .onSuccess { commissioned -> status = "Matter device commissioned to Google Home: " + commissioned.deviceName + ". Refresh Home Assistant after adding it there if you want it listed in this connector." }
            .onFailure { error -> status = "Matter commissioning did not complete: " + (error.localizedMessage ?: "cancelled or unsupported device") }
    }

    fun refresh() {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { gateway.listEntities() }
            result.onSuccess { entities = it; status = "Loaded ${it.size} supported devices from Home Assistant." }
                .onFailure { status = it.localizedMessage ?: "Could not load smart-home devices." }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().nightSky().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NovaTopBar(title = "SMART HOME", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
        })
        NovaGlassCard {
            Text("HOME ASSISTANT • SECURE CONNECTOR", color = colors.accent)
            OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS server URL") }, singleLine = true)
            OutlinedTextField(value = token, onValueChange = { token = it.take(4096) }, modifier = Modifier.fillMaxWidth(), label = { Text("Long-lived access token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            NovaButton(text = "SAVE ENCRYPTED CONNECTION", onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.saveConfig(baseUrl, token) }
                    result.onSuccess { token = ""; status = "Encrypted Home Assistant connection saved."; refresh() }
                        .onFailure { status = it.localizedMessage ?: "Connection settings were not saved." }
                    busy = false
                }
            }, enabled = !busy && baseUrl.isNotBlank() && token.length >= 16, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "REFRESH DEVICES", onClick = { refresh() }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "DISCOVER COMMISSIONED MATTER DEVICES", onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.listMatterEntities() }
                    result.onSuccess {
                        matterEntities = it
                        matterDiscoveryAvailable = true
                        status = if (it.isEmpty()) "No supported Matter entities are registered. Pair devices in Home Assistant first."
                            else "Discovered ${it.size} commissioned Matter entities."
                    }.onFailure {
                        status = it.localizedMessage ?: "Matter discovery failed. Check Home Assistant WebSocket access."
                    }
                    busy = false
                }
            }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "ADD MATTER DEVICE • QR COMMISSIONING", onClick = {
                busy = true
                val request = CommissioningRequest.builder().setStoreToGoogleFabric(true).build()
                Matter.getCommissioningClient(context).commissionDevice(request)
                    .addOnSuccessListener { sender ->
                        busy = false
                        matterCommissioningLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                    .addOnFailureListener { error ->
                        busy = false
                        status = "Could not start Matter commissioning: " + (error.localizedMessage ?: "Google Play services or Home API unavailable")
                    }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth())
            NovaButton(text = "ENTER PAIRING CODE / OPEN QR SCANNER", onClick = {
                navController.navigate("matter_commissioning")
            }, enabled = !busy, type = NovaButtonType.SECONDARY, modifier = Modifier.fillMaxWidth())
            Text("Uses Google Play services commissioning. A compatible Google Home/Matter hub, Google account consent and a commissionable Matter device are required.", color = colors.textSecondary)
            NovaButton(text = "FORGET CONNECTION", onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { gateway.clearConfig() }
                    result.onSuccess { entities = emptyList(); matterEntities = emptyList(); matterDiscoveryAvailable = false; selected = null; status = "Encrypted smart-home credentials cleared." }
                        .onFailure { status = it.localizedMessage ?: "Could not clear credentials." }
                }
            }, type = NovaButtonType.TEXT)
        }
        if (matterDiscoveryAvailable) {
            NovaGlassCard {
                Text("COMMISSIONED MATTER DEVICES", color = colors.accent)
                if (matterEntities.isEmpty()) {
                    Text("No supported Matter entities found. Pair devices through Home Assistant's Matter integration, then discover again.", color = colors.textSecondary)
                }
                matterEntities.forEach { entity ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(entity.name, color = colors.textPrimary)
                            Text("${entity.entityId} • ${entity.state}", color = colors.textSecondary)
                        }
                        NovaButton(text = "Control", onClick = { selected = entity }, type = NovaButtonType.TEXT)
                    }
                }
            }
        }
        NovaGlassCard {
            Text("SUPPORTED DEVICES", color = colors.accent)
            Text("Matter devices पहले Home Assistant के Matter integration में commission करें। यहाँ supported light, switch, fan, climate, cover और read-only sensor entities दिखाई देंगी। Native Matter commissioning इस screen में नहीं होती।", color = colors.textSecondary)
            if (entities.isEmpty()) Text("No devices loaded. Connect and refresh.", color = colors.textSecondary)
            entities.forEach { entity ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(entity.name, color = colors.textPrimary)
                        val reading = entity.state + if (entity.unit.isNotBlank()) " ${entity.unit}" else ""
                        Text("${entity.entityId} • $reading", color = colors.textSecondary)
                        if (entity.deviceClass.isNotBlank()) {
                            Text(entity.deviceClass.replace('_', ' '), color = colors.textSecondary)
                        }
                    }
                    NovaButton(text = if (selected?.entityId == entity.entityId) "Selected" else if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "Control" else "Details", onClick = { selected = entity }, type = NovaButtonType.TEXT)
                }
            }
        }
        selected?.let { entity ->
            NovaGlassCard {
                Text((if (entity.domain in setOf("light", "switch", "fan", "climate", "cover")) "CONTROL" else "SENSOR DETAILS") + " • ${entity.name}", color = colors.accent)
                when (entity.domain) {
                    "light", "switch", "fan" -> listOf("turn_on", "turn_off", "toggle").forEach { service ->
                        NovaButton(text = service.replace('_', ' ').uppercase(), onClick = { pendingService = service; showConfirm = true }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                    }
                    "cover" -> listOf("open_cover", "close_cover", "stop_cover").forEach { service ->
                        NovaButton(text = service.replace('_', ' ').uppercase(), onClick = { pendingService = service; showConfirm = true }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                    }
                    "climate" -> {
                        OutlinedTextField(value = temperature, onValueChange = { temperature = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) }, label = { Text("Temperature °C (16–30)") })
                        NovaButton(text = "SET TEMPERATURE", onClick = { pendingService = "set_temperature"; showConfirm = true }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Text("Read-only sensor • this entity can be observed but not controlled from Shraddha AI.", color = colors.textSecondary)
                }
            }
        }
        NovaGlassCard {
            Text("LOCAL MQTT • TLS BROKER", color = colors.accent)
            Text("Optional local-network broker adapter. The broker must expose TLS (ssl://host:8883) and implement the documented topic contract.", color = colors.textSecondary)
            OutlinedTextField(value = mqttUrl, onValueChange = { mqttUrl = it.take(300) }, modifier = Modifier.fillMaxWidth(), label = { Text("TLS broker URL • ssl://host:8883") }, singleLine = true)
            OutlinedTextField(value = mqttUser, onValueChange = { mqttUser = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("MQTT username") }, singleLine = true)
            OutlinedTextField(value = mqttPassword, onValueChange = { mqttPassword = it.take(512) }, modifier = Modifier.fillMaxWidth(), label = { Text("MQTT password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(value = mqttTopic, onValueChange = { mqttTopic = it.take(120) }, modifier = Modifier.fillMaxWidth(), label = { Text("Base topic") }, singleLine = true)
            NovaButton(text = "SAVE MQTT SETTINGS", onClick = {
                val saved = mqtt.saveConfig(mqttUrl, mqttUser, mqttPassword, mqttTopic)
                saved.onSuccess { mqttPassword = ""; status = "MQTT credentials saved in encrypted storage." }
                    .onFailure { status = it.localizedMessage ?: "MQTT settings invalid." }
            }, modifier = Modifier.fillMaxWidth(), enabled = mqttPassword.length >= 8)
            NovaButton(text = "CONNECT & SUBSCRIBE", onClick = {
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
            OutlinedTextField(value = mqttDevice, onValueChange = { mqttDevice = it.take(48) }, modifier = Modifier.fillMaxWidth(), label = { Text("Device ID") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(text = "ON", onClick = { mqttCommand = "ON"; mqttConfirm = true }, modifier = Modifier.weight(1f), enabled = mqttDevice.isNotBlank())
                NovaButton(text = "OFF", onClick = { mqttCommand = "OFF"; mqttConfirm = true }, modifier = Modifier.weight(1f), enabled = mqttDevice.isNotBlank(), type = NovaButtonType.SECONDARY)
            }
            NovaButton(text = "CLEAR MQTT SETTINGS", onClick = {
                mqtt.clearConfig().onSuccess { status = "MQTT settings cleared." }.onFailure { status = it.localizedMessage ?: "Could not clear MQTT settings." }
            }, type = NovaButtonType.TEXT)
        }
        NovaGlassCard { Text(status, color = colors.textSecondary) }
        Text("Matter QR commissioning uses Google Play services and the Google Home fabric. Home Assistant discovery is a separate integration. All device-control actions still require explicit confirmation and an allowlisted service.", color = colors.textSecondary)
    }
    if (mqttConfirm) {
        AlertDialog(onDismissRequest = { mqttConfirm = false }, title = { Text("Confirm MQTT command") },
            text = { Text("Publish $mqttCommand to $mqttTopic/$mqttDevice/set? This sends a real command to your local broker.") },
            confirmButton = { NovaButton(text = "PUBLISH", onClick = {
                mqttConfirm = false
                mqtt.publishCommand(mqttDevice, mqttCommand, true) { reportStatus(it) }
                    .onFailure { status = it.localizedMessage ?: "MQTT publish failed." }
            }) },
            dismissButton = { NovaButton(text = "CANCEL", onClick = { mqttConfirm = false }, type = NovaButtonType.TEXT) })
    }
    if (showConfirm) {
        AlertDialog(onDismissRequest = { showConfirm = false }, title = { Text("Confirm smart-home action") },
            text = { Text("Run $pendingService on ${selected?.entityId}? This sends a real command to your home.") },
            confirmButton = { NovaButton(text = "CONFIRM", onClick = {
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
            dismissButton = { NovaButton(text = "CANCEL", onClick = { showConfirm = false }, type = NovaButtonType.TEXT) })
    }
}
