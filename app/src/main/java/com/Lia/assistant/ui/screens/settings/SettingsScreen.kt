package com.Lia.assistant.ui.screens.settings

import `in`.shraddha.ai.brain.PersistentChatMemory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.VoiceGatewaySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import `in`.shraddha.ai.future.CouncilCostBudget
import `in`.shraddha.ai.future.ProactiveReturnConsent
import com.Lia.assistant.voice.ConversationMemory
import `in`.shraddha.ai.operator.VoiceToolActionJournal
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.ui.components.AccessibilitySettingsRow
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaSectionHeader
import com.Lia.assistant.ui.components.NovaSettingsRow
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.SerifFontFamily

@Composable
fun SettingsScreen(navController: NavController, appState: NovaAppState, modifier: Modifier = Modifier) {
    SettingsScreenContent(navController, appState, modifier)
}

@Composable
private fun SettingsScreenContent(
    navController: NavController,
    appState: NovaAppState,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    var proactiveReturnEnabled by remember { mutableStateOf(ProactiveReturnConsent.isEnabled(context)) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        proactiveReturnEnabled = granted
        ProactiveReturnConsent.setEnabled(context, granted)
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    var showGatewayDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showCostBudgetDialog by remember { mutableStateOf(false) }
    val initialCostSettings = remember { CouncilCostBudget.settings(context) }
    var monthlyBudgetInput by remember { mutableStateOf(if (initialCostSettings.monthlyLimitUsd > 0) initialCostSettings.monthlyLimitUsd.toString() else "") }
    var modelPricesInput by remember { mutableStateOf(initialCostSettings.pricesJson) }
    var costBudgetError by remember { mutableStateOf<String?>(null) }
    val savedGateway = remember { VoiceGatewaySettings.get(context) }
    var gatewayUrlInput by remember { mutableStateOf(savedGateway.baseUrl.ifBlank { VoiceGatewaySettings.DEFAULT_BASE_URL }) }
    var gatewayUsernameInput by remember { mutableStateOf("admin") }
    var gatewayPasswordInput by remember { mutableStateOf("") }
    var gatewaySaveError by remember { mutableStateOf(savedGateway.readError) }
    var gatewayConfigured by remember { mutableStateOf(VoiceGatewaySettings.isConfigured(context)) }
    var gatewayTesting by remember { mutableStateOf(false) }
    var gatewayTestStatus by remember { mutableStateOf<String?>(null) }
    val settingsScope = rememberCoroutineScope()
    var voiceMemoryEnabled by remember { mutableStateOf(PersistentChatMemory.isEnabled(context) || ConversationMemory.isPersistenceEnabled(context)) }
    var voiceMemoryError by remember { mutableStateOf<String?>(null) }
    var memoryCloudConsent by remember { mutableStateOf(false) }
    var memoryCloudEmail by remember { mutableStateOf("") }
    var memoryCloudPassword by remember { mutableStateOf("") }
    var memoryCloudStatus by remember { mutableStateOf<String?>(null) }
    var memoryCloudBusy by remember { mutableStateOf(false) }
    var shareMemoryWithCloudAi by remember { mutableStateOf(PersistentChatMemory.isCloudPromptSharingEnabled(context)) }
    var showDeleteConversationCloudConfirm by remember { mutableStateOf(false) }
    var freeProviderSelection by remember {
        mutableStateOf(
            context.getSharedPreferences("shraddha_free_provider_routing", android.content.Context.MODE_PRIVATE)
                .getStringSet("explicit_free_providers", emptySet()).orEmpty().toSet()
        )
    }
    var freeProviderStatus by remember { mutableStateOf<String?>(null) }
    var preferLocalModelInChat by remember {
        mutableStateOf(
            context.getSharedPreferences("shraddha_offline_model", android.content.Context.MODE_PRIVATE)
                .getBoolean("prefer_local_model_in_chat", true)
        )
    }
    val voiceActionJournal = remember { VoiceToolActionJournal(context) }
    val initialVoiceAction = remember { voiceActionJournal.latestResult() }
    var voiceActionEntry by remember { mutableStateOf(initialVoiceAction.getOrNull()) }
    var voiceActionError by remember { mutableStateOf(initialVoiceAction.exceptionOrNull()?.localizedMessage) }
    var showVoiceActionConfirm by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, voiceActionJournal) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val refreshed = voiceActionJournal.latestResult()
                voiceActionEntry = refreshed.getOrNull()
                voiceActionError = refreshed.exceptionOrNull()?.localizedMessage
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var screenOcrEnabled by remember { mutableStateOf(context.getSharedPreferences("shraddha_privacy", android.content.Context.MODE_PRIVATE).getBoolean("on_device_screen_ocr", false)) }
    var allowOnlineAi by remember { mutableStateOf(`in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)) }

    DisposableEffect(Unit) {
        onDispose {
            memoryCloudPassword = ""
        }
    }

    var expandedSettingsGroup by remember { mutableStateOf<String?>(null) }
    var showHomeDesignDialog by remember { mutableStateOf(false) }
    var showNameDialog by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf(appState.assistantName) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 100.dp)
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "वापस",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = "सेटिंग्स",
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
        }

        // Profile hero card
        NovaGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clickable { navController.navigate("profile") },
            elevation = 6.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(colors.accentGlow),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = "Avatar",
                        tint = colors.accent,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = appState.userName,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "सहायक: ${appState.assistantName} (${appState.personality.displayName})",
                        fontSize = 13.sp,
                        color = colors.textSecondary
                    )
                }
            }
        }

        // Shraddha AI settings, grouped around its own design system and capabilities.
        SettingsGroupHeader(
            title = "व्यक्तित्व",
            expanded = expandedSettingsGroup == "Personality",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Personality") null else "Personality" }
        )
        if (expandedSettingsGroup == "Personality") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "सहायक का नाम",
                    subtitle = appState.assistantName,
                    icon = Icons.Default.Mic,
                    onClick = {
                        nameInput = appState.assistantName
                        showNameDialog = true
                    }
                )
                NovaSettingsRow(
                    title = "व्यक्तित्व",
                    subtitle = appState.personality.displayName,
                    icon = Icons.Default.Person,
                    value = appState.personality.icon,
                    onClick = { navController.navigate("personality") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "आवाज़ और भाषा",
            expanded = expandedSettingsGroup == "Voice & Language",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Voice & Language") null else "Voice & Language" }
        )
        if (expandedSettingsGroup == "Voice & Language") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "बोलने की भाषा",
                    subtitle = appState.language.displayName,
                    icon = Icons.Default.Language,
                    onClick = { showLanguageDialog = true }
                )
                NovaSettingsRow(
                    title = "${appState.assistantName} Voice Engine",
                    subtitle = "कस्टम हिंदी-अंग्रेज़ी आवाज़ • बैकएंड सेटअप आवश्यक",
                    icon = Icons.Default.RecordVoiceOver,
                    onClick = {
                        android.widget.Toast.makeText(
                            context,
                            "Configure a licensed Hindi-English voice model at SHRADDHA_TTS_URL on your secure backend.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                )
                NovaSettingsRow(
                    title = "लाइव वॉइस बैकएंड",
                    subtitle = if (gatewayConfigured) "Secure HTTPS backend configured" else "Set up secure live voice access",
                    icon = Icons.Default.Security,
                    onClick = {
                        val current = VoiceGatewaySettings.get(context)
                        gatewayUrlInput = current.baseUrl.ifBlank { VoiceGatewaySettings.DEFAULT_BASE_URL }
                        gatewayUsernameInput = "admin"
                        gatewayPasswordInput = ""
                        gatewaySaveError = current.readError
                        showGatewayDialog = true
                    }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "चैट और मेमोरी",
            expanded = expandedSettingsGroup == "Chats & Memory",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Chats & Memory") null else "Chats & Memory" }
        )
        if (expandedSettingsGroup == "Chats & Memory") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "एन्क्रिप्टेड बातचीत मेमोरी",
                    subtitle = if (voiceMemoryEnabled) "Recent voice turns are saved encrypted on this phone" else "Off • voice turns stay in this session",
                    icon = Icons.Default.Speed,
                    switch = voiceMemoryEnabled,
                    onCheckedChange = { enabled ->
                        runCatching {
                            // Retire the previous voice-history store so a stale legacy opt-in
                            // cannot keep writing after the new consent toggle is turned off.
                            ConversationMemory.setPersistenceEnabled(context, false).getOrThrow()
                            PersistentChatMemory.setEnabled(context, enabled)
                        }
                            .onSuccess {
                                voiceMemoryEnabled = PersistentChatMemory.isEnabled(context)
                                voiceMemoryError = null
                                if (!enabled) {
                                    shareMemoryWithCloudAi = false
                                    memoryCloudConsent = false
                                    memoryCloudPassword = ""
                                    memoryCloudStatus = null
                                }
                            }
                            .onFailure { error ->
                                voiceMemoryEnabled = PersistentChatMemory.isEnabled(context)
                                voiceMemoryError = error.localizedMessage ?: "Could not update encrypted conversation memory."
                            }
                    }
                )
                voiceMemoryError?.let { error ->
                    Text(error, color = colors.error, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
                NovaSettingsRow(
                    title = "Allow saved memory in cloud AI prompts",
                    subtitle = if (shareMemoryWithCloudAi) "On • relevant saved recap may be sent with online AI requests" else "Off • saved recap stays on this device and is not added to cloud prompts",
                    icon = Icons.Default.Security,
                    switch = shareMemoryWithCloudAi,
                    onCheckedChange = { enabled ->
                        runCatching {
                            check(PersistentChatMemory.setCloudPromptSharingEnabled(context, enabled)) {
                                "Could not save cloud-memory sharing consent."
                            }
                        }.onSuccess {
                            shareMemoryWithCloudAi = enabled
                        }.onFailure {
                            shareMemoryWithCloudAi = PersistentChatMemory.isCloudPromptSharingEnabled(context)
                            voiceMemoryError = it.localizedMessage ?: "Could not update cloud memory sharing consent."
                        }
                    }
                )
                Text(
                    "Turning off local memory clears this device's recap. Any Firebase copy remains until you explicitly delete it below.",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    "Firebase backup for conversation recap",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp)
                )
                NovaSettingsRow(
                    title = "Allow conversation cloud sync",
                    subtitle = "Separate permission • manual upload/restore only • no background sync",
                    icon = Icons.Default.Security,
                    switch = memoryCloudConsent,
                    onCheckedChange = {
                        memoryCloudConsent = it
                        if (!it) memoryCloudPassword = ""
                    }
                )
                if (memoryCloudConsent) {
                    NovaTextField(
                        value = memoryCloudEmail,
                        onValueChange = { memoryCloudEmail = it.take(254) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        placeholder = "Firebase account email"
                    )
                    NovaTextField(
                        value = memoryCloudPassword,
                        onValueChange = { memoryCloudPassword = it.take(128) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        placeholder = "Firebase account password",
                        secret = true
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NovaButton(
                            text = "SYNC",
                            modifier = Modifier.weight(1f),
                            enabled = !memoryCloudBusy && PersistentChatMemory.isEnabled(context) && memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                            onClick = {
                                val account = memoryCloudEmail.trim()
                                val secret = memoryCloudPassword
                                memoryCloudBusy = true
                                memoryCloudStatus = "Uploading encrypted conversation recap…"
                                settingsScope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            PersistentChatMemory.syncToCloud(context.applicationContext, true, account, secret)
                                        }
                                        memoryCloudStatus = result.fold(
                                            { "Conversation recap encrypted and saved to Firebase." },
                                            { "Sync failed: ${it.localizedMessage ?: "unknown error"}" }
                                        )
                                    } finally {
                                        memoryCloudBusy = false
                                        memoryCloudPassword = ""
                                    }
                                }
                            }
                        )
                        NovaButton(
                            text = "RESTORE",
                            modifier = Modifier.weight(1f),
                            type = NovaButtonType.SECONDARY,
                            enabled = PersistentChatMemory.isEnabled(context) && memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                            onClick = {
                                val account = memoryCloudEmail.trim()
                                val secret = memoryCloudPassword
                                memoryCloudBusy = true
                                memoryCloudStatus = "Downloading and decrypting conversation recap…"
                                settingsScope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            PersistentChatMemory.restoreFromCloud(context.applicationContext, true, account, secret)
                                        }
                                        memoryCloudStatus = result.fold(
                                            { found -> if (found) "Conversation recap restored to encrypted local memory." else "No conversation recap found for this Firebase account." },
                                            { "Restore failed: ${it.localizedMessage ?: "unknown error"}" }
                                        )
                                    } finally {
                                        memoryCloudBusy = false
                                        memoryCloudPassword = ""
                                    }
                                }
                            }
                        )
                    }
                    NovaButton(
                        text = "CREATE FIREBASE ACCOUNT",
                        type = NovaButtonType.SECONDARY,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        enabled = !memoryCloudBusy && memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                        onClick = {
                            val account = memoryCloudEmail.trim()
                            val secret = memoryCloudPassword
                            memoryCloudBusy = true
                            memoryCloudStatus = "Creating Firebase account…"
                            settingsScope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        `in`.shraddha.ai.cloud.FirebaseCloudVault(context.applicationContext)
                                            .createAccount(account, secret)
                                    }
                                    memoryCloudStatus = result.fold(
                                        { "Firebase account created. You can now sync or restore this conversation recap." },
                                        { "Account creation failed: ${it.localizedMessage ?: "unknown error"}" }
                                    )
                                } finally {
                                    memoryCloudBusy = false
                                    memoryCloudPassword = ""
                                }
                            }
                        }
                    )
                    NovaButton(
                        text = "DELETE FIREBASE COPY",
                        type = NovaButtonType.TEXT,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        enabled = memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                        onClick = { if (!memoryCloudBusy) showDeleteConversationCloudConfirm = true }
                    )
                    memoryCloudStatus?.let {
                        Text(it, color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
                NovaSettingsRow(
                    title = "Chat History",
                    subtitle = "Review saved conversations",
                    icon = Icons.Default.VolumeUp,
                    onClick = { navController.navigate("history") }
                )
                NovaSettingsRow(
                    title = "People Memory",
                    subtitle = "Consent-based encrypted people notes",
                    icon = Icons.Default.Person,
                    onClick = { navController.navigate("people_memory") }
                )
            }
        }

        }

        if (voiceActionError != null || voiceActionEntry?.state in setOf("EXECUTING", "FAILED")) {
            NovaSectionHeader(title = "Voice Action Recovery")
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    Text(
                        text = voiceActionError ?: "A previous voice action may not have a confirmed result.",
                        color = if (voiceActionError != null) colors.error else colors.textPrimary,
                        fontSize = 13.sp
                    )
                    voiceActionEntry?.takeIf { it.state in setOf("EXECUTING", "FAILED") }?.let { entry ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Tool: ${entry.tool} • State: ${entry.state}",
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "Check the target app yourself before confirming. This does not repeat or execute the action.",
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        NovaButton(
                            text = "I checked the app — mark verified",
                            onClick = { showVoiceActionConfirm = true },
                            type = NovaButtonType.SECONDARY,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        SettingsGroupHeader(
            title = "रूप और अनुभव",
            expanded = expandedSettingsGroup == "Look & Feel",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Look & Feel") null else "Look & Feel" }
        )
        if (expandedSettingsGroup == "Look & Feel") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "होम स्क्रीन डिज़ाइन",
                    subtitle = when (appState.homeDesign) {
                        "ROYAL_3D" -> "Royal 3D • layered premium dashboard"
                        "COSMIC_ORB" -> "Cosmic Orb • immersive orb-first layout"
                        "AI_ROBOT" -> "AI Robot • avatar and assistant controls"
                        "EXECUTIVE" -> "Executive • compact command dashboard"
                        else -> "Shraddha Signature • elegant glass layout"
                    },
                    icon = Icons.Default.ColorLens,
                    onClick = { showHomeDesignDialog = true }
                )
                NovaSettingsRow(
                    title = "सहायक की तस्वीर और प्रोफ़ाइल",
                    subtitle = "Change the ${appState.assistantName} avatar and profile details",
                    icon = Icons.Default.Person,
                    onClick = { navController.navigate("profile") }
                )
                NovaSettingsRow(
                    title = "3D ऑर्ब शैली",
                    subtitle = appState.orbStyle,
                    icon = Icons.Default.ColorLens,
                    onClick = { navController.navigate("orb_style") }
                )
                NovaSettingsRow(
                    title = "थीम मोड",
                    subtitle = appState.themeMode,
                    icon = Icons.Default.DarkMode,
                    onClick = {
                        val nextMode = when (appState.themeMode) {
                            "DARK" -> "LIGHT"
                            "LIGHT" -> "SYSTEM"
                            else -> "DARK"
                        }
                        appState.applyThemeMode(context, nextMode)
                    }
                )
                NovaSettingsRow(
                    title = "कम एनिमेशन",
                    subtitle = "पार्टिकल और पैरालैक्स मूवमेंट कम करें",
                    icon = Icons.Default.Animation,
                    switch = appState.reducedMotion,
                    onCheckedChange = { appState.applyReducedMotion(context, it) }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "कनेक्शन",
            expanded = expandedSettingsGroup == "Connections",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Connections") null else "Connections" }
        )
        if (expandedSettingsGroup == "Connections") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "API कीज़",
                    subtitle = "Create and securely add keys for Gemini, OpenAI, Groq, Claude and Perplexity",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("api_keys") }
                )
                NovaSettingsRow(
                    title = "AI प्रदाता",
                    subtitle = "Tap to switch between supported providers",
                    icon = Icons.Default.Key,
                    value = appState.aiProvider,
                    onClick = {
                        val providers = listOf("GEMINI", "OPENAI", "GROQ", "CLAUDE", "PERPLEXITY")
                        val currentIndex = providers.indexOf(appState.aiProvider).let { if (it < 0) 0 else it }
                        val nextProvider = providers[(currentIndex + 1) % providers.size]
                        appState.applyAiProvider(context, nextProvider)
                        android.widget.Toast.makeText(context, "AI provider: $nextProvider", android.widget.Toast.LENGTH_SHORT).show()
                    }
                )
                NovaSettingsRow(
                    title = "चैट में ऑफ़लाइन मॉडल को प्राथमिकता दें",
                    subtitle = if (preferLocalModelInChat) "Imported on-device model runs before cloud AI; local failure never uploads your prompt" else "Use the selected AI provider when local knowledge cannot answer",
                    icon = Icons.Default.Speed,
                    switch = preferLocalModelInChat,
                    onCheckedChange = { enabled ->
                        val saved = context.getSharedPreferences("shraddha_offline_model", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean("prefer_local_model_in_chat", enabled).commit()
                        if (saved) {
                            preferLocalModelInChat = enabled
                        } else {
                            android.widget.Toast.makeText(context, "Could not save offline-first preference.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                )
                Text(
                    "Free API failover",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp)
                )
                Text(
                    "Select only providers whose free quota you have personally verified. Paid providers are never added automatically.",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    "Select at least two configured providers. Your current AI Provider must also be selected; Allow Online AI must be ON.",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                listOf("GEMINI", "GROQ", "OPENAI", "CLAUDE", "PERPLEXITY").forEach { provider ->
                    NovaSettingsRow(
                        title = provider,
                        subtitle = if (provider in freeProviderSelection) "Eligible for user-approved transient-failure fallback" else "Not selected for free fallback",
                        switch = provider in freeProviderSelection,
                        onCheckedChange = { enabled ->
                            freeProviderSelection = if (enabled) freeProviderSelection + provider else freeProviderSelection - provider
                            freeProviderStatus = null
                        }
                    )
                }
                NovaButton(
                    text = "SAVE FREE PROVIDER SELECTION",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    onClick = {
                        runCatching {
                            check(`in`.shraddha.ai.future.MainBrainProviderGateway.setFreeFailoverProviders(
                                context,
                                freeProviderSelection.toList()
                            )) { "Could not save provider routing preferences." }
                        }.onSuccess {
                            freeProviderStatus = if (freeProviderSelection.isEmpty()) {
                                "Free provider failover is off."
                            } else if (freeProviderSelection.size == 1) {
                                "Saved: ${freeProviderSelection.sorted().joinToString()}. Add another verified free provider to enable failover."
                            } else if (appState.aiProvider !in freeProviderSelection) {
                                "Saved, but current provider ${appState.aiProvider} is not selected. Choose it as well to activate failover."
                            } else {
                                "Saved: ${freeProviderSelection.sorted().joinToString()}. Only selected, configured providers can be used."
                            }
                        }.onFailure {
                            freeProviderStatus = "Could not save provider selection: ${it.localizedMessage}"
                        }
                    }
                )
                freeProviderStatus?.let {
                    Text(it, color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
                NovaSettingsRow(
                    title = "ऑनलाइन AI की अनुमति",
                    subtitle = "Off by default. When enabled, cloud AI features may send the content needed for that feature to the configured provider. Provider pricing and quotas vary; this is consent, not a spending cap.",
                    icon = Icons.Default.Security,
                    switch = allowOnlineAi,
                    onCheckedChange = { enabled ->
                        val saved = `in`.shraddha.ai.link.DeviceLinkManager.updateOnlineAiConsent(context, enabled)
                        if (saved) {
                            allowOnlineAi = enabled
                            if (!enabled) {
                                com.Lia.assistant.voice.VoiceSessionManager.stop()
                                com.Lia.assistant.voice.VoiceForegroundService.stop(context)
                                com.Lia.assistant.voice.ShraddhaSpeechClient.stopPlayback()
                                context.stopService(android.content.Intent(context, `in`.shraddha.ai.vision.LiveEyesCameraService::class.java))
                            }
                        } else {
                            android.widget.Toast.makeText(context,
                                "Online AI consent could not be saved. The previous setting remains active.",
                                android.widget.Toast.LENGTH_LONG).show()
                            allowOnlineAi = `in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)
                        }
                    }
                )
                NovaSettingsRow(
                    title = "डिवाइस अनुमतियाँ",
                    subtitle = "Microphone, Contacts, Camera and Calls",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("permissions") }
                )
                AccessibilitySettingsRow()
            }
        }

        }

        SettingsGroupHeader(
            title = "मुख्य AI • API खर्च नियंत्रण",
            expanded = expandedSettingsGroup == "Main Brain • API Cost Control",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Main Brain • API Cost Control") null else "Main Brain • API Cost Control" }
        )
        if (expandedSettingsGroup == "Main Brain • API Cost Control") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "मासिक API खर्च सीमा",
                    subtitle = if (monthlyBudgetInput.isBlank() || monthlyBudgetInput.toDoubleOrNull() == 0.0)
                        "Disabled • enter a USD limit to stop calls automatically"
                    else "Limit: USD $monthlyBudgetInput • spent this month: USD ${"%.4f".format(CouncilCostBudget.monthlySpendUsd(context))}",
                    icon = Icons.Default.Speed,
                    onClick = {
                        val current = CouncilCostBudget.settings(context)
                        monthlyBudgetInput = if (current.monthlyLimitUsd > 0) current.monthlyLimitUsd.toString() else ""
                        modelPricesInput = current.pricesJson
                        costBudgetError = null
                        showCostBudgetDialog = true
                    }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "गोपनीयता और सुरक्षा",
            expanded = expandedSettingsGroup == "Privacy & Security",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Privacy & Security") null else "Privacy & Security" }
        )
        if (expandedSettingsGroup == "Privacy & Security") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "डिवाइस पर स्क्रीन पढ़ना",
                    subtitle = if (screenOcrEnabled) "Hindi + English • processed on this phone" else "Off • optional screen text recognition",
                    icon = Icons.Default.Visibility,
                    switch = screenOcrEnabled,
                    onCheckedChange = {
                        screenOcrEnabled = it
                        context.getSharedPreferences("shraddha_privacy", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean("on_device_screen_ocr", it).apply()
                    }
                )
                NovaSettingsRow(
                    title = "गोपनीयता केंद्र",
                    subtitle = "Review privacy information and controls",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("privacy") }
                )
                NovaSettingsRow(
                    title = "Windows पर वापसी रिमाइंडर",
                    subtitle = if (proactiveReturnEnabled) "Enabled • paired Windows device may suggest resuming a conversation" else "Off by default • no proactive notifications",
                    icon = Icons.Default.Notifications,
                    switch = proactiveReturnEnabled,
                    onCheckedChange = { enabled ->
                        if (!enabled) {
                            proactiveReturnEnabled = false
                            ProactiveReturnConsent.setEnabled(context, false)
                        } else if (
                            Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            proactiveReturnEnabled = true
                            ProactiveReturnConsent.setEnabled(context, true)
                        }
                    }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "ब्रॉडकास्ट और वॉइस रूम",
            expanded = expandedSettingsGroup == "Broadcast & Voice Rooms",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Broadcast & Voice Rooms") null else "Broadcast & Voice Rooms" }
        )
        if (expandedSettingsGroup == "Broadcast & Voice Rooms") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "लाइव वॉइस खोलें",
                    subtitle = "Start a voice session • mute or end it anytime",
                    icon = Icons.Default.VolumeUp,
                    onClick = { navController.navigate("voice") }
                )
                NovaSettingsRow(
                    title = "WhatsApp, SMS और कॉल",
                    subtitle = "Review and confirm messages or open the phone dialer",
                    icon = Icons.Default.Call,
                    onClick = { navController.navigate("communication_hub") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "AI ऑटोमेशन",
            expanded = expandedSettingsGroup == "AI Automation",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "AI Automation") null else "AI Automation" }
        )
        if (expandedSettingsGroup == "AI Automation") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = "ऑफ़लाइन टास्क हैंडऑफ़",
                        subtitle = "Queue, track and cancel background AI work",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("offline_task_handoff") }
                    )
                    NovaSettingsRow(
                        title = "लाइब्रेरी और प्लगइन केंद्र",
                        subtitle = "Official downloads for OCR, voice, local AI and PC automation libraries",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("plugins") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = "क्रिएशन और 3D टूल्स",
            expanded = expandedSettingsGroup == "Creation & 3D Tools",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Creation & 3D Tools") null else "Creation & 3D Tools" }
        )
        if (expandedSettingsGroup == "Creation & 3D Tools") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = "वेबसाइट / ऐप बिल्डर",
                        subtitle = "Generate and refine a website project",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("forge") }
                    )
                    NovaSettingsRow(
                        title = "YouTube वीडियो प्रकाशित करें",
                        subtitle = "Upload videos with your own Google OAuth authorization",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("youtube_publisher") }
                    )
                    NovaSettingsRow(
                        title = "CAD / 3D एक्सपोर्ट",
                        subtitle = "Import OBJ and export OBJ, STL or PLY locally",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("cad_export") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = "ऐप की जानकारी और सहायता",
            expanded = expandedSettingsGroup == "About & Support",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "About & Support") null else "About & Support" }
        )
        if (expandedSettingsGroup == "About & Support") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "${appState.assistantName} के बारे में",
                    subtitle = "Version, developer contact and copyright",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("about") }
                )
            }
        }
        }

    }

    if (showHomeDesignDialog) {
        val designs = listOf(
            "SHRADDHA_SIGNATURE" to ("Shraddha Signature" to "Elegant layered glass cards and spacious hero"),
            "ROYAL_3D" to ("Royal 3D" to "Deep 3D panels, raised controls and premium depth"),
            "COSMIC_ORB" to ("Cosmic Orb" to "Large animated orb with immersive assistant focus"),
            "AI_ROBOT" to ("AI Robot" to "Avatar-led assistant layout with quick control dock"),
            "EXECUTIVE" to ("Executive" to "Compact command dashboard with grouped tools")
        )
        AlertDialog(
            onDismissRequest = { showHomeDesignDialog = false },
            title = { Text("Choose Home Screen Design", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("These options change the screen layout and component arrangement—not just its colors.", color = colors.textSecondary, fontSize = 12.sp)
                    designs.forEach { (id, details) ->
                        NovaGlassCard(
                            modifier = Modifier.fillMaxWidth().clickable {
                                appState.applyHomeDesign(context, id)
                                showHomeDesignDialog = false
                                android.widget.Toast.makeText(context, "${details.first} design applied", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(details.first, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(details.second, color = colors.textSecondary, fontSize = 11.sp)
                                }
                                if (appState.homeDesign == id) Text("✓ ACTIVE", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            },
            confirmButton = { NovaButton(text = "हो गया", onClick = { showHomeDesignDialog = false }) }
        )
    }

    if (showDeleteConversationCloudConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConversationCloudConfirm = false },
            title = { Text("Delete Firebase conversation copy?", color = colors.textPrimary) },
            text = { Text("This permanently deletes only the encrypted conversation recap from Firebase. The local encrypted recap on this phone will not be changed.", color = colors.textSecondary) },
            confirmButton = {
                NovaButton(
                    text = "Delete cloud copy",
                    enabled = !memoryCloudBusy,
                    onClick = {
                        showDeleteConversationCloudConfirm = false
                        val account = memoryCloudEmail.trim()
                        val secret = memoryCloudPassword
                        memoryCloudBusy = true
                        memoryCloudStatus = "Deleting only the encrypted Firebase conversation copy…"
                        settingsScope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    PersistentChatMemory.deleteCloudCopy(context.applicationContext, true, account, secret)
                                }
                                memoryCloudStatus = result.fold(
                                    { deleted -> if (deleted) "Firebase conversation copy deleted. Local encrypted memory was not changed." else "No Firebase conversation copy was found." },
                                    { "Cloud deletion failed: ${it.localizedMessage ?: "unknown error"}" }
                                )
                            } finally {
                                memoryCloudBusy = false
                                memoryCloudPassword = ""
                            }
                        }
                    }
                )
            },
            dismissButton = {
                NovaButton(text = "रद्द करें", type = NovaButtonType.TEXT, onClick = { showDeleteConversationCloudConfirm = false })
            },
            containerColor = colors.surfaceRaised
        )
    }

    // Secure Voice Gateway Dialog
    if (showGatewayDialog) {
        AlertDialog(
            onDismissRequest = { showGatewayDialog = false },
            title = { Text(text = "Secure Voice Backend", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        text = "The HTTPS backend URL is prefilled. Sign in with the Shraddha AI username and password. The password is sent only to the secure backend for verification; the app stores the signed, short-lived session token encrypted on this device. Gemini Live voice requires GEMINI_API_KEY on the server.",
                        fontSize = 13.sp,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    NovaTextField(
                        value = gatewayUrlInput,
                        onValueChange = { gatewayUrlInput = it },
                        placeholder = VoiceGatewaySettings.DEFAULT_BASE_URL
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = gatewayUsernameInput,
                        onValueChange = { gatewayUsernameInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Login username") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = gatewayPasswordInput,
                        onValueChange = { gatewayPasswordInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Login password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    if (gatewaySaveError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(gatewaySaveError!!, color = colors.error, fontSize = 12.sp)
                    }
                    gatewayTestStatus?.let { status ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            status,
                            color = if (status.startsWith("Backend connected")) colors.success else colors.error,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NovaButton(
                        text = if (gatewayTesting) "Testing…" else "Test Backend",
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.SECONDARY,
                        enabled = !gatewayTesting,
                        onClick = {
                            val saved = VoiceGatewaySettings.login(context, gatewayUrlInput, gatewayUsernameInput, gatewayPasswordInput)
                            saved.onFailure {
                                gatewaySaveError = it.localizedMessage ?: "Could not save backend settings"
                            }.onSuccess {
                                gatewayConfigured = true
                                gatewayPasswordInput = ""
                                gatewaySaveError = null
                                gatewayTesting = true
                                gatewayTestStatus = "Signing in and checking the HTTPS backend and server-side Gemini API configuration…"
                                settingsScope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val diagnostic = VoiceGatewaySettings.testConnection(context)
                                            val providers = VoiceGatewaySettings.configuredProviders(context).orEmpty()
                                            check("GEMINI" in providers) {
                                                "Backend login OK, but GEMINI_API_KEY is not configured on the server. " + diagnostic
                                            }
                                            diagnostic
                                        }
                                    }
                                    gatewayTestStatus = result.fold(
                                        onSuccess = { diagnostic ->
                                            "Backend connected. Gemini Live is configured. $diagnostic"
                                        },
                                        onFailure = { "Backend connection failed: ${it.localizedMessage ?: "Unknown error"}" }
                                    )
                                    gatewayTesting = false
                                }
                            }
                        }
                    )
                    NovaButton(
                        text = "सेव करें",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val result = VoiceGatewaySettings.login(context, gatewayUrlInput, gatewayUsernameInput, gatewayPasswordInput)
                            result.onSuccess {
                                gatewayConfigured = true
                                gatewayPasswordInput = ""
                                gatewaySaveError = null
                                gatewayTestStatus = null
                                showGatewayDialog = false
                            }.onFailure {
                                gatewaySaveError = it.localizedMessage ?: "Could not save backend settings"
                            }
                        }
                    )
                }
            },
            dismissButton = {
                NovaButton(
                    text = "Clear",
                    onClick = {
                        runCatching { VoiceGatewaySettings.clear(context) }
                            .onSuccess {
                                gatewayUrlInput = ""
                                gatewayPasswordInput = ""
                                gatewayConfigured = false
                                gatewaySaveError = null
                                showGatewayDialog = false
                            }
                            .onFailure {
                                gatewaySaveError = it.localizedMessage ?: "Could not clear saved backend settings"
                            }
                    },
                    type = NovaButtonType.TEXT
                )
            },
            containerColor = colors.surfaceRaised
        )
    }

    if (showCostBudgetDialog) {
        AlertDialog(
            onDismissRequest = { showCostBudgetDialog = false },
            title = { Text("Main Brain API Cost Budget", color = colors.textPrimary) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Set an estimated monthly USD spend ceiling for metered Main Brain text-provider calls. Provider-reported tokens are priced after each response; once the estimate reaches the limit, further metered calls are blocked. The response that crosses the limit may already have been billed. Calls without reliable token counters (including Live voice and custom TTS) are blocked while a limit is enabled. A zero/blank limit disables enforcement. This is not a provider-side hard spending cap.",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = monthlyBudgetInput,
                        onValueChange = { monthlyBudgetInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Monthly limit (USD)") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Model prices (JSON)", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Use exact provider/model names and USD per 1 million tokens. Example: [{\"provider\":\"OPENAI\",\"model\":\"gpt-4.1-mini\",\"inputUsdPerMillionTokens\":0.4,\"outputUsdPerMillionTokens\":1.6}]",
                        color = colors.textSecondary,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = modelPricesInput,
                        onValueChange = { modelPricesInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Price table JSON") },
                        minLines = 4,
                        maxLines = 8
                    )
                    if (costBudgetError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(costBudgetError!!, color = colors.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                NovaButton(text = "बजट सेव करें", onClick = {
                    val limit = monthlyBudgetInput.trim().ifBlank { "0" }.toDoubleOrNull()
                    if (limit == null) {
                        costBudgetError = "Enter a valid monthly USD amount."
                    } else {
                        runCatching { CouncilCostBudget.saveSettings(context, limit, modelPricesInput) }
                            .onSuccess {
                                costBudgetError = null
                                showCostBudgetDialog = false
                            }
                            .onFailure { costBudgetError = it.localizedMessage ?: "Could not save API cost settings." }
                    }
                })
            },
            dismissButton = {
                NovaButton(text = "बंद करें", onClick = { showCostBudgetDialog = false }, type = NovaButtonType.TEXT)
            },
            containerColor = colors.surfaceRaised
        )
    }

    // Assistant Name Dialog
    if (showVoiceActionConfirm) {
        AlertDialog(
            onDismissRequest = { showVoiceActionConfirm = false },
            title = { Text("Confirm voice action recovery") },
            text = { Text("Have you personally checked the target app and confirmed whether the previous action completed? This only records your confirmation; it will not run the action again.") },
            confirmButton = {
                NovaButton(text = "Yes, I checked", onClick = {
                    showVoiceActionConfirm = false
                    val entry = voiceActionEntry
                    if (entry != null && voiceActionJournal.markManuallyVerified(entry.taskId)) {
                        val refreshed = voiceActionJournal.latestResult()
                        voiceActionEntry = refreshed.getOrNull()
                        voiceActionError = refreshed.exceptionOrNull()?.localizedMessage
                    } else {
                        voiceActionError = "Could not save manual verification. The previous action remains unresolved."
                    }
                })
            },
            dismissButton = {
                NovaButton(text = "रद्द करें", onClick = { showVoiceActionConfirm = false }, type = NovaButtonType.TEXT)
            }
        )
    }

    if (showLanguageDialog) {
        val languageOptions = listOf(
            LanguagePreference.AUTO,
            LanguagePreference.HINDI,
            LanguagePreference.HINGLISH,
            LanguagePreference.ENGLISH,
            LanguagePreference.MARATHI,
            LanguagePreference.SANSKRIT,
            LanguagePreference.PAWARI
        )
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text("Choose spoken language", color = colors.textPrimary) },
            text = {
                Column {
                    languageOptions.forEach { language ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    appState.applyLanguage(context, language)
                                    showLanguageDialog = false
                                }
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = appState.language == language,
                                onClick = {
                                    appState.applyLanguage(context, language)
                                    showLanguageDialog = false
                                }
                            )
                            Text(
                                language.displayName,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                NovaButton(
                    text = "बंद करें",
                    onClick = { showLanguageDialog = false },
                    type = NovaButtonType.TEXT
                )
            },
            containerColor = colors.surfaceRaised
        )
    }

    if (showNameDialog) {
        AlertDialog(
            onDismissRequest = { showNameDialog = false },
            title = { Text(text = "Rename Assistant", color = colors.textPrimary) },
            text = {
                NovaTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    placeholder = "अपना पसंदीदा नाम लिखें"
                )
            },
            confirmButton = {
                NovaButton(
                    text = "सेव करें",
                    onClick = {
                        appState.applyAssistantName(context, nameInput)
                        showNameDialog = false
                    }
                )
            },
            dismissButton = {
                NovaButton(
                    text = "रद्द करें",
                    onClick = { showNameDialog = false },
                    type = NovaButtonType.TEXT
                )
            },
            containerColor = colors.surfaceRaised
        )
    }
}

@Composable
private fun SettingsGroupHeader(title: String, expanded: Boolean, onClick: () -> Unit) {
    val colors = LocalNovaColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(if (expanded) "−" else "+", color = colors.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
