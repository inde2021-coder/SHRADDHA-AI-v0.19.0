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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.layout.navigationBarsPadding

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
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val settingsScopeForManual = rememberCoroutineScope()
    var manualSaving by remember { mutableStateOf(false) }
    val manualLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null && !manualSaving) {
            manualSaving = true
            settingsScopeForManual.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.assets.open("shraddha_hindi_manual.txt").use { input ->
                            requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                }
                manualSaving = false
                android.widget.Toast.makeText(
                    context,
                    if (isEnglishUi) { if (result.isSuccess) "Hindi manual saved." else "Could not save the manual. Please try again." } else { if (result.isSuccess) "हिंदी Manual सेव हो गया।" else "Manual सेव नहीं हुआ। दोबारा प्रयास करें।" },
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }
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
    var gatewayUrlInput by remember { mutableStateOf("") }
    var gatewayUsernameInput by remember { mutableStateOf("") }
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
            .navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp)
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
                    contentDescription = if (isEnglishUi) "Back" else "वापस",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = if (isEnglishUi) "Settings" else "सेटिंग्स",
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                Spacer(modifier = Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (appState.userName.equals("Friend", ignoreCase = true)) { if (isEnglishUi) "Friend" else "मित्र" } else appState.userName,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    val personalityLabel = when (appState.personality.displayName.trim().lowercase()) {
                        "normal" -> if (isEnglishUi) "Normal" else "सामान्य"
                        "friend" -> if (isEnglishUi) "Friendly" else "मित्रवत"
                        else -> appState.personality.displayName
                    }
                    Text(
                        text = if (isEnglishUi) "Assistant: ${appState.assistantName} ($personalityLabel)" else "सहायक: ${appState.assistantName} ($personalityLabel)",
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            NovaSettingsRow(
                title = if (isEnglishUi) "Download Hindi manual" else "हिंदी Manual डाउनलोड करें",
                subtitle = if (isEnglishUi) { if (manualSaving) "Saving…" else "Save to phone • available offline" } else { if (manualSaving) "सेव हो रहा है…" else "फोन में सेव करें • ऑफलाइन उपलब्ध" },
                icon = Icons.Default.Build,
                onClick = {
                    if (!manualSaving) {
                        runCatching { manualLauncher.launch("Shraddha_AI_Hindi_Manual.txt") }
                            .onFailure {
                                android.widget.Toast.makeText(context, if (isEnglishUi) "Could not open the file save dialog." else "फाइल सेव करने का विकल्प नहीं खुला।", android.widget.Toast.LENGTH_LONG).show()
                            }
                    }
                }
            )
        }

        // Shraddha AI settings, grouped around its own design system and capabilities.
        SettingsGroupHeader(
            title = if (isEnglishUi) "Personality" else "व्यक्तित्व",
            expanded = expandedSettingsGroup == "Personality",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Personality") null else "Personality" }
        )
        if (expandedSettingsGroup == "Personality") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Assistant name" else "सहायक का नाम",
                    subtitle = appState.assistantName,
                    icon = Icons.Default.Mic,
                    onClick = {
                        nameInput = appState.assistantName
                        showNameDialog = true
                    }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Personality" else "व्यक्तित्व",
                    subtitle = appState.personality.displayName,
                    icon = Icons.Default.Person,
                    value = appState.personality.icon,
                    onClick = { navController.navigate("personality") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "Voice & Language" else "आवाज़ और भाषा",
            expanded = expandedSettingsGroup == "Voice & Language",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Voice & Language") null else "Voice & Language" }
        )
        if (expandedSettingsGroup == "Voice & Language") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "App language" else "ऐप की भाषा",
                    subtitle = appState.language.displayName,
                    icon = Icons.Default.Language,
                    onClick = { showLanguageDialog = true }
                )
                NovaSettingsRow(
                    title = "${appState.assistantName} Voice Engine",
                    subtitle = if (isEnglishUi) "Custom Hindi-English voice • backend setup required" else "कस्टम हिंदी-अंग्रेज़ी आवाज़ • बैकएंड सेटअप आवश्यक",
                    icon = Icons.Default.RecordVoiceOver,
                    onClick = {
                        android.widget.Toast.makeText(
                            context,
                            if (isEnglishUi) "Configure a licensed Hindi-English voice model through SHRADDHA_TTS_URL on your secure backend." else "अपने सुरक्षित बैकएंड पर SHRADDHA_TTS_URL में लाइसेंस प्राप्त हिंदी-अंग्रेज़ी वॉइस मॉडल कॉन्फ़िगर करें।",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Live voice backend" else "लाइव वॉइस बैकएंड",
                    subtitle = if (gatewayConfigured) { if (isEnglishUi) "Secure HTTPS backend configured" else "सुरक्षित HTTPS बैकएंड कॉन्फ़िगर है" } else { if (isEnglishUi) "Set up secure live voice access" else "सुरक्षित लाइव वॉइस एक्सेस सेट करें" },
                    icon = Icons.Default.Security,
                    onClick = {
                        val current = VoiceGatewaySettings.get(context)
                        gatewayUrlInput = ""
                        gatewayUsernameInput = ""
                        gatewayPasswordInput = ""
                        gatewaySaveError = current.readError
                        showGatewayDialog = true
                    }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "Chat & memory" else "चैट और मेमोरी",
            expanded = expandedSettingsGroup == "Chat & memory",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Chat & memory") null else "Chat & memory" }
        )
        if (expandedSettingsGroup == "Chat & memory") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Encrypted conversation memory" else "एन्क्रिप्टेड बातचीत मेमोरी",
                    subtitle = if (voiceMemoryEnabled) { if (isEnglishUi) "Recent voice conversations are encrypted on this phone" else "हाल की वॉइस बातचीत इस फ़ोन पर एन्क्रिप्ट करके सेव होती है" } else { if (isEnglishUi) "Off • voice conversations stay in this session only" else "बंद • वॉइस बातचीत केवल इसी सत्र में रहेगी" },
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
                    title = if (isEnglishUi) "Allow saved memory in cloud AI prompts" else "क्लाउड AI प्रॉम्प्ट में सेव की गई मेमोरी की अनुमति",
                    subtitle = if (isEnglishUi) { if (shareMemoryWithCloudAi) "On • relevant saved summaries may be sent with online AI requests" else "Off • saved summaries stay on this device and are not added to cloud prompts" } else { if (shareMemoryWithCloudAi) "चालू • संबंधित सेव सारांश ऑनलाइन AI अनुरोधों के साथ भेजा जा सकता है" else "बंद • सेव सारांश इसी डिवाइस पर रहेगा और क्लाउड प्रॉम्प्ट में नहीं जाएगा" },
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
                    if (isEnglishUi) "Turning off local memory deletes this device’s summary. The Firebase copy remains until you delete it separately below." else "लोकल मेमोरी बंद करने पर इस डिवाइस का सारांश मिट जाएगा। Firebase की कॉपी नीचे से अलग से मिटाने तक बनी रहेगी।",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    if (isEnglishUi) "Firebase conversation-summary backup" else "बातचीत के सारांश का Firebase बैकअप",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp)
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Enable conversation cloud sync" else "बातचीत का क्लाउड सिंक चालू करें",
                    subtitle = if (isEnglishUi) "Separate consent • manual upload/restore only • no background sync" else "अलग अनुमति • केवल मैन्युअल अपलोड/रिस्टोर • बैकग्राउंड सिंक नहीं",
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
                        placeholder = if (isEnglishUi) "Firebase account email" else "Firebase खाते का ईमेल"
                    )
                    NovaTextField(
                        value = memoryCloudPassword,
                        onValueChange = { memoryCloudPassword = it.take(128) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        placeholder = if (isEnglishUi) "Firebase account password" else "Firebase खाते का पासवर्ड",
                        secret = true
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NovaButton(
                            text = if (isEnglishUi) "Sync" else "सिंक करें",
                            modifier = Modifier.weight(1f),
                            enabled = !memoryCloudBusy && PersistentChatMemory.isEnabled(context) && memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                            onClick = {
                                val account = memoryCloudEmail.trim()
                                val secret = memoryCloudPassword
                                memoryCloudBusy = true
                                memoryCloudStatus = if (isEnglishUi) "Uploading encrypted conversation summary…" else "एन्क्रिप्टेड बातचीत का सारांश अपलोड हो रहा है…"
                                settingsScope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            PersistentChatMemory.syncToCloud(context.applicationContext, true, account, secret)
                                        }
                                        memoryCloudStatus = result.fold(
                                            { if (isEnglishUi) "Conversation summary encrypted and saved to Firebase." else "बातचीत का सारांश एन्क्रिप्ट करके Firebase में सेव किया गया।" },
                                            { if (isEnglishUi) "Sync failed: ${it.localizedMessage ?: "Unknown error"}" else "सिंक विफल: ${it.localizedMessage ?: "अज्ञात त्रुटि"}" }
                                        )
                                    } finally {
                                        memoryCloudBusy = false
                                        memoryCloudPassword = ""
                                    }
                                }
                            }
                        )
                        NovaButton(
                            text = if (isEnglishUi) "Restore" else "रिस्टोर करें",
                            modifier = Modifier.weight(1f),
                            type = NovaButtonType.SECONDARY,
                            enabled = PersistentChatMemory.isEnabled(context) && memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                            onClick = {
                                val account = memoryCloudEmail.trim()
                                val secret = memoryCloudPassword
                                memoryCloudBusy = true
                                memoryCloudStatus = if (isEnglishUi) "Downloading and decrypting conversation summary…" else "बातचीत का सारांश डाउनलोड और डिक्रिप्ट हो रहा है…"
                                settingsScope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            PersistentChatMemory.restoreFromCloud(context.applicationContext, true, account, secret)
                                        }
                                        memoryCloudStatus = result.fold(
                                            { found -> if (isEnglishUi) { if (found) "Conversation summary restored to encrypted local memory." else "No conversation summary was found for this Firebase account." } else { if (found) "बातचीत का सारांश एन्क्रिप्टेड लोकल मेमोरी में वापस लाया गया।" else "इस Firebase खाते के लिए बातचीत का कोई सारांश नहीं मिला।" } },
                                            { if (isEnglishUi) "Restore failed: ${it.localizedMessage ?: "Unknown error"}" else "रिस्टोर विफल: ${it.localizedMessage ?: "अज्ञात त्रुटि"}" }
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
                        text = if (isEnglishUi) "CREATE FIREBASE ACCOUNT" else "FIREBASE खाता बनाएँ",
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
                                        { if (isEnglishUi) "Firebase account created. You can now sync or restore your conversation summary." else "Firebase खाता बन गया। अब आप बातचीत का सारांश सिंक या रिस्टोर कर सकते हैं।" },
                                        { if (isEnglishUi) "Account creation failed: ${it.localizedMessage ?: "Unknown error"}" else "खाता बनाना विफल: ${it.localizedMessage ?: "अज्ञात त्रुटि"}" }
                                    )
                                } finally {
                                    memoryCloudBusy = false
                                    memoryCloudPassword = ""
                                }
                            }
                        }
                    )
                    NovaButton(
                        text = if (isEnglishUi) "DELETE FIREBASE COPY" else "FIREBASE कॉपी मिटाएँ",
                        type = NovaButtonType.TEXT,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        enabled = memoryCloudEmail.isNotBlank() && memoryCloudPassword.length >= 8,
                        onClick = { if (!memoryCloudBusy) showDeleteConversationCloudConfirm = true }
                    )
                    memoryCloudStatus?.let {
                        Text(it, color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
                NovaSettingsRow(
                    title = if (isEnglishUi) "Chat history" else "चैट इतिहास",
                    subtitle = if (isEnglishUi) "View saved conversations" else "सेव की गई बातचीत देखें",
                    icon = Icons.Default.VolumeUp,
                    onClick = { navController.navigate("history") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "People memory" else "लोगों की मेमोरी",
                    subtitle = if (isEnglishUi) "Permission-based encrypted contact notes" else "अनुमति-आधारित एन्क्रिप्टेड संपर्क नोट्स",
                    icon = Icons.Default.Person,
                    onClick = { navController.navigate("people_memory") }
                )
            }
        }

        }

        if (voiceActionError != null || voiceActionEntry?.state in setOf("EXECUTING", "FAILED")) {
            NovaSectionHeader(title = if (isEnglishUi) "Voice action review" else "वॉइस कार्रवाई की जाँच")
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    Text(
                        text = voiceActionError ?: if (isEnglishUi) "The previous voice action has not been confirmed yet." else "पिछली वॉइस कार्रवाई का परिणाम अभी पुष्ट नहीं है।",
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
                            text = if (isEnglishUi) "Check the target app yourself before confirming. This will not run the action again." else "पुष्टि करने से पहले लक्ष्य ऐप में स्वयं जाँचें। इससे कार्रवाई दोबारा नहीं चलेगी।",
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
            title = if (isEnglishUi) "Appearance & experience" else "रूप और अनुभव",
            expanded = expandedSettingsGroup == "Look & Feel",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Look & Feel") null else "Look & Feel" }
        )
        if (expandedSettingsGroup == "Look & Feel") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Home screen design" else "होम स्क्रीन डिज़ाइन",
                    subtitle = when (appState.homeDesign) {
                        "ROYAL_3D" -> if (isEnglishUi) "Royal 3D • premium layered dashboard" else "रॉयल 3D • प्रीमियम लेयर्ड डैशबोर्ड"
                        "COSMIC_ORB" -> if (isEnglishUi) "Cosmic Orb • orb-focused layout" else "कॉस्मिक ऑर्ब • ऑर्ब-केंद्रित लेआउट"
                        "AI_ROBOT" -> if (isEnglishUi) "AI Robot • avatar and assistant controls" else "AI रोबोट • अवतार और सहायक नियंत्रण"
                        "EXECUTIVE" -> if (isEnglishUi) "Executive • compact command dashboard" else "एग्ज़ीक्यूटिव • कॉम्पैक्ट कमांड डैशबोर्ड"
                        else -> if (isEnglishUi) "Shraddha Signature • elegant glass layout" else "श्रद्धा सिग्नेचर • आकर्षक ग्लास लेआउट"
                    },
                    icon = Icons.Default.ColorLens,
                    onClick = { showHomeDesignDialog = true }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Assistant photo & profile" else "सहायक की तस्वीर और प्रोफ़ाइल",
                    subtitle = if (isEnglishUi) "Change ${appState.assistantName}’s avatar and profile details" else "${appState.assistantName} का अवतार और प्रोफ़ाइल विवरण बदलें",
                    icon = Icons.Default.Person,
                    onClick = { navController.navigate("profile") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "3D orb style" else "3D ऑर्ब शैली",
                    subtitle = appState.orbStyle,
                    icon = Icons.Default.ColorLens,
                    onClick = { navController.navigate("orb_style") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Theme mode" else "थीम मोड",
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
                    title = if (isEnglishUi) "Reduce animations" else "कम एनिमेशन",
                    subtitle = if (isEnglishUi) "Reduce particle and parallax movement" else "पार्टिकल और पैरालैक्स मूवमेंट कम करें",
                    icon = Icons.Default.Animation,
                    switch = appState.reducedMotion,
                    onCheckedChange = { appState.applyReducedMotion(context, it) }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "Connections" else "कनेक्शन",
            expanded = expandedSettingsGroup == "Connections",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Connections") null else "Connections" }
        )
        if (expandedSettingsGroup == "Connections") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "API keys" else "API कीज़",
                    subtitle = if (isEnglishUi) "Securely add API keys for Gemini, OpenAI, Groq, Claude and Perplexity" else "Gemini, OpenAI, Groq, Claude और Perplexity की API keys सुरक्षित रूप से जोड़ें",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("api_keys") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "AI provider" else "AI प्रदाता",
                    subtitle = if (isEnglishUi) "Tap to switch between available AI providers" else "उपलब्ध AI प्रदाताओं में बदलने के लिए टैप करें",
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
                    title = if (isEnglishUi) "Prefer offline model in chat" else "चैट में ऑफ़लाइन मॉडल को प्राथमिकता दें",
                    subtitle = if (preferLocalModelInChat) { if (isEnglishUi) "The imported on-device model runs before cloud AI; if local inference fails, the prompt is not uploaded." else "क्लाउड AI से पहले डिवाइस का इम्पोर्ट किया मॉडल चलेगा; लोकल विफल होने पर प्रॉम्प्ट अपलोड नहीं होगा" } else { if (isEnglishUi) "Use the selected AI provider when local knowledge cannot answer." else "लोकल जानकारी से उत्तर न मिलने पर चुना हुआ AI प्रदाता इस्तेमाल करें" },
                    icon = Icons.Default.Speed,
                    switch = preferLocalModelInChat,
                    onCheckedChange = { enabled ->
                        val saved = context.getSharedPreferences("shraddha_offline_model", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean("prefer_local_model_in_chat", enabled).commit()
                        if (saved) {
                            preferLocalModelInChat = enabled
                        } else {
                            android.widget.Toast.makeText(context, if (isEnglishUi) "Could not save offline-priority setting." else "ऑफ़लाइन-प्राथमिकता सेटिंग सेव नहीं हो सकी।", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                )
                Text(
                    if (isEnglishUi) "Free API failover providers" else "मुफ़्त API वैकल्पिक प्रदाता",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp)
                )
                Text(
                    if (isEnglishUi) "Select only providers whose free quota you have personally verified. Paid providers will not be added automatically." else "केवल उन्हीं प्रदाताओं को चुनें जिनका मुफ़्त कोटा आपने स्वयं जाँचा है। भुगतान वाले प्रदाता अपने-आप नहीं जुड़ेंगे।",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    "Select at least two configured providers. Your current AI Provider must also be selected; Allow Online AI must be ON.",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
                listOf("GEMINI", "GROQ", "OPENAI", "CLAUDE", "PERPLEXITY").forEach { provider ->
                    NovaSettingsRow(
                        title = provider,
                        subtitle = if (provider in freeProviderSelection) { if (isEnglishUi) "May be used as a fallback during a temporary failure, with your consent" else "अस्थायी विफलता पर आपकी अनुमति से विकल्प के रूप में उपयोग होगा" } else { if (isEnglishUi) "Not selected as a free fallback" else "मुफ़्त विकल्प के रूप में चयनित नहीं" },
                        switch = provider in freeProviderSelection,
                        onCheckedChange = { enabled ->
                            freeProviderSelection = if (enabled) freeProviderSelection + provider else freeProviderSelection - provider
                            freeProviderStatus = null
                        }
                    )
                }
                NovaButton(
                    text = if (isEnglishUi) "Save free-provider selection" else "मुफ़्त प्रदाता चयन सेव करें",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    onClick = {
                        runCatching {
                            check(`in`.shraddha.ai.future.MainBrainProviderGateway.setFreeFailoverProviders(
                                context,
                                freeProviderSelection.toList()
                            )) { if (isEnglishUi) "Could not save AI provider routing settings." else "AI प्रदाता रूटिंग सेटिंग सेव नहीं हो सकी।" }
                        }.onSuccess {
                            freeProviderStatus = if (freeProviderSelection.isEmpty()) {
                                if (isEnglishUi) "Free-provider fallback is off." else "मुफ़्त प्रदाता विकल्प बंद है।"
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
                    Text(it, color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
                NovaSettingsRow(
                    title = if (isEnglishUi) "Allow online AI" else "ऑनलाइन AI की अनुमति",
                    subtitle = if (isEnglishUi) "Off by default. When enabled, content needed for cloud AI may be sent to the selected provider. Provider pricing and limits vary; this is consent, not a spending cap." else "डिफ़ॉल्ट रूप से बंद। चालू करने पर क्लाउड AI सुविधा के लिए आवश्यक सामग्री चुने गए प्रदाता को भेजी जा सकती है। प्रदाता की कीमत और सीमा अलग-अलग होती है; यह अनुमति है, खर्च की सीमा नहीं।",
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
                                if (isEnglishUi) "Could not save online-AI consent. The previous setting remains active." else "ऑनलाइन AI की अनुमति सेव नहीं हो सकी। पिछली सेटिंग ही लागू है।",
                                android.widget.Toast.LENGTH_LONG).show()
                            allowOnlineAi = `in`.shraddha.ai.future.OnlineAiConsent.isAllowed(context)
                        }
                    }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Device permissions" else "डिवाइस अनुमतियाँ",
                    subtitle = if (isEnglishUi) "Microphone, contacts, camera and calls" else "माइक्रोफ़ोन, संपर्क, कैमरा और कॉल",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("permissions") }
                )
                AccessibilitySettingsRow()
            }
        }

        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "Core AI • API cost controls" else "मुख्य AI • API खर्च नियंत्रण",
            expanded = expandedSettingsGroup == "Core AI • API cost controls",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Core AI • API cost controls") null else "Core AI • API cost controls" }
        )
        if (expandedSettingsGroup == "Core AI • API cost controls") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Monthly API spending limit" else "मासिक API खर्च सीमा",
                    subtitle = if (monthlyBudgetInput.isBlank() || monthlyBudgetInput.toDoubleOrNull() == 0.0)
                        if (isEnglishUi) "Off • enter a USD limit to automatically pause requests" else "बंद • अनुरोध अपने-आप रोकने के लिए USD सीमा दर्ज करें"
                    else if (isEnglishUi) "Limit: USD $monthlyBudgetInput • spent this month: USD ${"%.4f".format(CouncilCostBudget.monthlySpendUsd(context))}" else "सीमा: USD $monthlyBudgetInput • इस महीने खर्च: USD ${"%.4f".format(CouncilCostBudget.monthlySpendUsd(context))}",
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
            title = if (isEnglishUi) "Privacy & security" else "गोपनीयता और सुरक्षा",
            expanded = expandedSettingsGroup == "Privacy & Security",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Privacy & Security") null else "Privacy & Security" }
        )
        if (expandedSettingsGroup == "Privacy & Security") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Read screen on device" else "डिवाइस पर स्क्रीन पढ़ना",
                    subtitle = if (screenOcrEnabled) { if (isEnglishUi) "Hindi + English • processed on this phone" else "हिंदी + अंग्रेज़ी • इसी फ़ोन पर प्रोसेस होगा" } else { if (isEnglishUi) "Off • optional on-device screen text recognition" else "बंद • वैकल्पिक स्क्रीन टेक्स्ट पहचान" },
                    icon = Icons.Default.Visibility,
                    switch = screenOcrEnabled,
                    onCheckedChange = {
                        screenOcrEnabled = it
                        context.getSharedPreferences("shraddha_privacy", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean("on_device_screen_ocr", it).apply()
                    }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Privacy center" else "गोपनीयता केंद्र",
                    subtitle = if (isEnglishUi) "View privacy information and controls" else "गोपनीयता जानकारी और नियंत्रण देखें",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("privacy") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "Windows return reminder" else "Windows पर वापसी रिमाइंडर",
                    subtitle = if (isEnglishUi) { if (proactiveReturnEnabled) "On • a connected Windows device may suggest resuming a conversation" else "Off by default • no notifications are sent in advance" } else { if (proactiveReturnEnabled) "चालू • जुड़ा Windows डिवाइस बातचीत फिर शुरू करने का सुझाव दे सकता है" else "डिफ़ॉल्ट रूप से बंद • पहले से कोई सूचना नहीं भेजी जाएगी" },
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
            title = if (isEnglishUi) "Broadcast & voice rooms" else "ब्रॉडकास्ट और वॉइस रूम",
            expanded = expandedSettingsGroup == "Broadcast & Voice Rooms",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Broadcast & Voice Rooms") null else "Broadcast & Voice Rooms" }
        )
        if (expandedSettingsGroup == "Broadcast & Voice Rooms") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "Open live voice" else "लाइव वॉइस खोलें",
                    subtitle = if (isEnglishUi) "Start a voice session • mute or end it anytime" else "वॉइस सत्र शुरू करें • कभी भी म्यूट या समाप्त करें",
                    icon = Icons.Default.VolumeUp,
                    onClick = { navController.navigate("voice") }
                )
                NovaSettingsRow(
                    title = if (isEnglishUi) "WhatsApp, SMS & calls" else "WhatsApp, SMS और कॉल",
                    subtitle = if (isEnglishUi) "Review and confirm messages, or open the phone dialer" else "संदेशों की समीक्षा कर पुष्टि करें या फ़ोन डायलर खोलें",
                    icon = Icons.Default.Call,
                    onClick = { navController.navigate("communication_hub") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "AI automation" else "AI ऑटोमेशन",
            expanded = expandedSettingsGroup == "AI Automation",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "AI Automation") null else "AI Automation" }
        )
        if (expandedSettingsGroup == "AI Automation") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = if (isEnglishUi) "Offline task handoff" else "ऑफ़लाइन टास्क हैंडऑफ़",
                        subtitle = if (isEnglishUi) "Queue, track and cancel background AI tasks" else "बैकग्राउंड AI कार्य कतार में रखें, ट्रैक करें और रद्द करें",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("offline_task_handoff") }
                    )
                    NovaSettingsRow(
                        title = if (isEnglishUi) "Library & plugin center" else "लाइब्रेरी और प्लगइन केंद्र",
                        subtitle = if (isEnglishUi) "Official downloads for OCR, voice, local AI and PC automation libraries" else "OCR, वॉइस, लोकल AI और PC ऑटोमेशन लाइब्रेरी के आधिकारिक डाउनलोड",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("plugins") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "Creation & 3D tools" else "क्रिएशन और 3D टूल्स",
            expanded = expandedSettingsGroup == "Creation & 3D Tools",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Creation & 3D Tools") null else "Creation & 3D Tools" }
        )
        if (expandedSettingsGroup == "Creation & 3D Tools") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = if (isEnglishUi) "Website / app builder" else "वेबसाइट / ऐप बिल्डर",
                        subtitle = if (isEnglishUi) "Create and improve website projects" else "वेबसाइट प्रोजेक्ट बनाएँ और बेहतर करें",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("forge") }
                    )
                    NovaSettingsRow(
                        title = if (isEnglishUi) "Publish YouTube video" else "YouTube वीडियो प्रकाशित करें",
                        subtitle = if (isEnglishUi) "Upload videos using your Google OAuth authorization" else "अपने Google OAuth प्राधिकरण से वीडियो अपलोड करें",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("youtube_publisher") }
                    )
                    NovaSettingsRow(
                        title = if (isEnglishUi) "CAD / 3D export" else "CAD / 3D एक्सपोर्ट",
                        subtitle = if (isEnglishUi) "Import OBJ and export OBJ, STL or PLY files to your device" else "OBJ इम्पोर्ट करें और OBJ, STL या PLY फ़ाइल डिवाइस पर एक्सपोर्ट करें",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("cad_export") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = if (isEnglishUi) "App information & help" else "ऐप की जानकारी और सहायता",
            expanded = expandedSettingsGroup == "About & Support",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "About & Support") null else "About & Support" }
        )
        if (expandedSettingsGroup == "About & Support") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = if (isEnglishUi) "About ${appState.assistantName}" else "${appState.assistantName} के बारे में",
                    subtitle = if (isEnglishUi) "Version, developer contact and copyright" else "वर्ज़न, डेवलपर संपर्क और कॉपीराइट",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("about") }
                )
            }
        }
        }

    }

    if (showHomeDesignDialog) {
        val designs = listOf(
            "SHRADDHA_SIGNATURE" to ((if (isEnglishUi) "Shraddha Signature" else "श्रद्धा सिग्नेचर") to (if (isEnglishUi) "Layered glass cards and an open hero layout" else "खूबसूरत लेयर्ड ग्लास कार्ड और खुला हीरो लेआउट")),
            "ROYAL_3D" to ((if (isEnglishUi) "Royal 3D" else "रॉयल 3D") to (if (isEnglishUi) "Deep 3D panels, raised controls and a premium look" else "गहराई वाले 3D पैनल, उभरे हुए कंट्रोल और प्रीमियम लुक")),
            "COSMIC_ORB" to ((if (isEnglishUi) "Cosmic Orb" else "कॉस्मिक ऑर्ब") to (if (isEnglishUi) "Large animated orb and assistant-focused experience" else "बड़ा एनिमेटेड ऑर्ब और सहायक पर केंद्रित अनुभव")),
            "AI_ROBOT" to ((if (isEnglishUi) "AI Robot" else "AI रोबोट") to (if (isEnglishUi) "Avatar-based assistant layout with quick controls" else "अवतार आधारित सहायक लेआउट और तुरंत कंट्रोल")),
            "EXECUTIVE" to ((if (isEnglishUi) "Executive" else "एग्जीक्यूटिव") to (if (isEnglishUi) "Compact command dashboard with grouped tools" else "समूहों में व्यवस्थित टूल वाला कॉम्पैक्ट कमांड डैशबोर्ड"))
        )
        AlertDialog(
            onDismissRequest = { showHomeDesignDialog = false },
            title = { Text(if (isEnglishUi) "Choose home screen design" else "होम स्क्रीन डिज़ाइन चुनें", color = colors.textPrimary) },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isEnglishUi) "These options change the screen layout and component arrangement, not just the colors." else "ये विकल्प केवल रंग नहीं, बल्कि स्क्रीन का लेआउट और कंपोनेंट की व्यवस्था भी बदलते हैं।", color = colors.textSecondary, fontSize = 13.sp)
                    designs.forEach { (id, details) ->
                        NovaGlassCard(
                            modifier = Modifier.fillMaxWidth().clickable {
                                appState.applyHomeDesign(context, id)
                                showHomeDesignDialog = false
                                android.widget.Toast.makeText(context, if (isEnglishUi) "${details.first} design applied" else "${details.first} डिज़ाइन लागू हुआ", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(details.first, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(details.second, color = colors.textSecondary, fontSize = 12.sp)
                                }
                                if (appState.homeDesign == id) Text(if (isEnglishUi) "✓ Active" else "✓ सक्रिय", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            },
            confirmButton = { NovaButton(text = if (isEnglishUi) "Done" else "हो गया", onClick = { showHomeDesignDialog = false }) }
        )
    }

    if (showDeleteConversationCloudConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConversationCloudConfirm = false },
            title = { Text(if (isEnglishUi) "Delete the saved Firebase conversation copy?" else "Firebase में सेव बातचीत की कॉपी मिटाएँ?", color = colors.textPrimary) },
            text = { Text(if (isEnglishUi) "This permanently deletes only the encrypted conversation summary saved in Firebase. The encrypted local memory on this phone will not change." else "इससे केवल Firebase में सेव एन्क्रिप्टेड बातचीत का सारांश स्थायी रूप से मिटेगा। इस फ़ोन की लोकल एन्क्रिप्टेड मेमोरी नहीं बदलेगी।", color = colors.textSecondary) },
            confirmButton = {
                NovaButton(
                    text = if (isEnglishUi) "Delete cloud copy" else "क्लाउड कॉपी मिटाएँ",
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
                                    { deleted -> if (isEnglishUi) { if (deleted) "Firebase conversation copy deleted. Local encrypted memory was not changed." else "No conversation copy was found in Firebase." } else { if (deleted) "Firebase में बातचीत की कॉपी मिटा दी गई। लोकल एन्क्रिप्टेड मेमोरी नहीं बदली।" else "Firebase में बातचीत की कोई कॉपी नहीं मिली।" } },
                                    { if (isEnglishUi) "Could not delete cloud copy: ${it.localizedMessage ?: "Unknown error"}" else "क्लाउड से मिटाना विफल: ${it.localizedMessage ?: "अज्ञात त्रुटि"}" }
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
                NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", type = NovaButtonType.TEXT, onClick = { showDeleteConversationCloudConfirm = false })
            },
            containerColor = colors.surfaceRaised
        )
    }

    // Secure Voice Gateway Dialog
    if (showGatewayDialog) {
        AlertDialog(
            onDismissRequest = { showGatewayDialog = false },
            title = { Text(text = if (isEnglishUi) "Secure voice backend" else "सुरक्षित वॉइस बैकएंड", color = colors.textPrimary) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = if (isEnglishUi) "Sign in to the secure HTTPS backend with your username and password. Your password is sent only to the backend for verification; this app stores only a signed, short-lived session token encrypted on this device. The server needs GEMINI_API_KEY for Gemini Live voice." else "सुरक्षित HTTPS बैकएंड पर अपने यूज़रनेम और पासवर्ड से लॉगिन करें। पासवर्ड केवल सत्यापन के लिए सुरक्षित बैकएंड को भेजा जाता है; ऐप इस डिवाइस पर केवल हस्ताक्षरित, सीमित अवधि का सेशन टोकन एन्क्रिप्ट करके रखता है। Gemini Live वॉइस के लिए सर्वर पर GEMINI_API_KEY आवश्यक है।",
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
                        placeholder = { Text(if (isEnglishUi) "Login username" else "लॉगिन यूज़रनेम") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = gatewayPasswordInput,
                        onValueChange = { gatewayPasswordInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (isEnglishUi) "Login password" else "लॉगिन पासवर्ड") },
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
                            color = if (status.startsWith("बैकएंड जुड़ गया") || status.startsWith("Backend connected")) colors.success else colors.error,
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
                        text = if (isEnglishUi) { if (gatewayTesting) "Checking…" else "Test backend" } else { if (gatewayTesting) "जाँच जारी…" else "बैकएंड जाँचें" },
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.SECONDARY,
                        enabled = !gatewayTesting,
                        onClick = {
                            val saved = VoiceGatewaySettings.login(context, gatewayUrlInput.trim().ifBlank { VoiceGatewaySettings.DEFAULT_BASE_URL }, gatewayUsernameInput, gatewayPasswordInput)
                            saved.onFailure {
                                gatewaySaveError = it.localizedMessage ?: if (isEnglishUi) "Could not save backend settings." else "बैकएंड सेटिंग सेव नहीं हो सकी"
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
                                                (if (isEnglishUi) "Backend login succeeded, but GEMINI_API_KEY is not configured on the server. " else "बैकएंड लॉगिन सफल, लेकिन सर्वर पर GEMINI_API_KEY कॉन्फ़िगर नहीं है। ") + diagnostic
                                            }
                                            diagnostic
                                        }
                                    }
                                    gatewayTestStatus = result.fold(
                                        onSuccess = { diagnostic ->
                                            if (isEnglishUi) "Backend connected. Gemini Live is configured. $diagnostic" else "बैकएंड जुड़ गया. Gemini Live कॉन्फ़िगर है। $diagnostic"
                                        },
                                        onFailure = { if (isEnglishUi) "Backend connection failed: ${it.localizedMessage ?: "Unknown error"}" else "बैकएंड कनेक्शन विफल: ${it.localizedMessage ?: "अज्ञात त्रुटि"}" }
                                    )
                                    gatewayTesting = false
                                }
                            }
                        }
                    )
                    NovaButton(
                        text = if (isEnglishUi) "Save" else "सेव करें",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val result = VoiceGatewaySettings.login(context, gatewayUrlInput.trim().ifBlank { VoiceGatewaySettings.DEFAULT_BASE_URL }, gatewayUsernameInput, gatewayPasswordInput)
                            result.onSuccess {
                                gatewayConfigured = true
                                gatewayPasswordInput = ""
                                gatewaySaveError = null
                                gatewayTestStatus = null
                                showGatewayDialog = false
                            }.onFailure {
                                gatewaySaveError = it.localizedMessage ?: if (isEnglishUi) "Could not save backend settings." else "बैकएंड सेटिंग सेव नहीं हो सकी"
                            }
                        }
                    )
                }
            },
            dismissButton = {
                NovaButton(
                    text = if (isEnglishUi) "Remove" else "हटाएँ",
                    onClick = {
                        runCatching { VoiceGatewaySettings.clear(context) }
                            .onSuccess {
                                gatewayUrlInput = ""
                                gatewayUsernameInput = ""
                                gatewayPasswordInput = ""
                                gatewayConfigured = false
                                gatewaySaveError = null
                                showGatewayDialog = false
                            }
                            .onFailure {
                                gatewaySaveError = it.localizedMessage ?: if (isEnglishUi) "Could not remove saved backend settings." else "सेव की गई बैकएंड सेटिंग हटाई नहीं जा सकी"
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
            title = { Text(if (isEnglishUi) "Main AI API spending budget" else "मुख्य AI API खर्च बजट", color = colors.textPrimary) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(
                        if (isEnglishUi) "Set an estimated monthly USD limit for Main Brain text-provider calls. Costs are added after each response using provider-reported tokens. Further metered calls are paused when the estimate reaches the limit, but a response that crosses the limit may already incur a charge. Calls without reliable token counts (such as Live Voice and custom TTS) are blocked while a limit is active. A blank or zero limit disables this control. This is not a hard spending cap enforced by the provider." else "Main Brain के टेक्स्ट प्रदाता कॉल के लिए अनुमानित मासिक USD खर्च सीमा तय करें। हर जवाब के बाद प्रदाता से मिले टोकन के आधार पर लागत जोड़ी जाती है। अनुमानित खर्च सीमा तक पहुँचने पर आगे के मापे जाने वाले कॉल रोक दिए जाते हैं। जिस जवाब से सीमा पार होती है, उसका शुल्क पहले ही लग सकता है। जिन कॉल में भरोसेमंद टोकन गणना उपलब्ध नहीं है (जैसे Live Voice और कस्टम TTS), वे सीमा चालू रहने पर रोक दिए जाएँगे। शून्य या खाली सीमा से नियंत्रण बंद रहता है। यह प्रदाता की ओर से लागू की गई कठोर खर्च सीमा नहीं है।",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = monthlyBudgetInput,
                        onValueChange = { monthlyBudgetInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (isEnglishUi) "Monthly limit (USD)" else "मासिक सीमा (USD)") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(if (isEnglishUi) "Model prices (JSON)" else "मॉडल की कीमतें (JSON)", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (isEnglishUi) "Enter the exact provider and model name with USD prices per million tokens. Example: [{\"provider\":\"OPENAI\",\"model\":\"gpt-4.1-mini\",\"inputUsdPerMillionTokens\":0.4,\"outputUsdPerMillionTokens\":1.6}]" else "प्रदाता और मॉडल का सटीक नाम तथा प्रति 10 लाख टोकन की USD कीमत दें। उदाहरण: [{\"provider\":\"OPENAI\",\"model\":\"gpt-4.1-mini\",\"inputUsdPerMillionTokens\":0.4,\"outputUsdPerMillionTokens\":1.6}]",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = modelPricesInput,
                        onValueChange = { modelPricesInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (isEnglishUi) "Model price table JSON" else "कीमत तालिका JSON") },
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
                NovaButton(text = if (isEnglishUi) "Save budget" else "बजट सेव करें", onClick = {
                    val limit = monthlyBudgetInput.trim().ifBlank { "0" }.toDoubleOrNull()
                    if (limit == null) {
                        costBudgetError = if (isEnglishUi) "Enter a valid monthly USD limit." else "मासिक USD सीमा की सही राशि दर्ज करें।"
                    } else {
                        runCatching { CouncilCostBudget.saveSettings(context, limit, modelPricesInput) }
                            .onSuccess {
                                costBudgetError = null
                                showCostBudgetDialog = false
                            }
                            .onFailure { costBudgetError = it.localizedMessage ?: if (isEnglishUi) "Could not save API spending settings." else "API खर्च सेटिंग सेव नहीं हो सकी।" }
                    }
                })
            },
            dismissButton = {
                NovaButton(text = if (isEnglishUi) "Close" else "बंद करें", onClick = { showCostBudgetDialog = false }, type = NovaButtonType.TEXT)
            },
            containerColor = colors.surfaceRaised
        )
    }

    // Assistant Name Dialog
    if (showVoiceActionConfirm) {
        AlertDialog(
            onDismissRequest = { showVoiceActionConfirm = false },
            title = { Text(if (isEnglishUi) "Confirm voice action" else "वॉइस कार्रवाई की पुष्टि करें") },
            text = { Text(if (isEnglishUi) "Have you checked the target app yourself and confirmed that the previous action completed? This only saves your confirmation; it will not run the action again." else "क्या आपने लक्ष्य ऐप में स्वयं जाँचकर पुष्टि की है कि पिछली कार्रवाई पूरी हुई? इससे केवल आपकी पुष्टि सेव होगी; कार्रवाई दोबारा नहीं चलेगी।") },
            confirmButton = {
                NovaButton(text = if (isEnglishUi) "Yes, I checked" else "हाँ, मैंने जाँच लिया", onClick = {
                    showVoiceActionConfirm = false
                    val entry = voiceActionEntry
                    if (entry != null && voiceActionJournal.markManuallyVerified(entry.taskId)) {
                        val refreshed = voiceActionJournal.latestResult()
                        voiceActionEntry = refreshed.getOrNull()
                        voiceActionError = refreshed.exceptionOrNull()?.localizedMessage
                    } else {
                        voiceActionError = if (isEnglishUi) "Could not save manual confirmation. The previous action remains unresolved." else "मैन्युअल पुष्टि सेव नहीं हो सकी। पिछली कार्रवाई अभी अनसुलझी है।"
                    }
                })
            },
            dismissButton = {
                NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", onClick = { showVoiceActionConfirm = false }, type = NovaButtonType.TEXT)
            }
        )
    }

    if (showLanguageDialog) {
        val languageOptions = listOf(
            LanguagePreference.HINDI,
            LanguagePreference.ENGLISH
        )
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(if (isEnglishUi) "Choose app language" else "ऐप की भाषा चुनें", color = colors.textPrimary) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                ) {
                    languageOptions.forEach { language ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (appState.applyLanguage(context, language)) {
                                        showLanguageDialog = false
                                        (context as? android.app.Activity)?.recreate()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            if (isEnglishUi) "Could not save the app language. Please try again." else "ऐप की भाषा save नहीं हो सकी। कृपया दोबारा प्रयास करें।",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = appState.language == language,
                                onClick = {
                                    if (appState.applyLanguage(context, language)) {
                                        showLanguageDialog = false
                                        (context as? android.app.Activity)?.recreate()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            if (isEnglishUi) "Could not save the app language. Please try again." else "ऐप की भाषा save नहीं हो सकी। कृपया दोबारा प्रयास करें।",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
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
                    text = if (isEnglishUi) "Close" else "बंद करें",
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
            title = { Text(text = if (isEnglishUi) "Change assistant name" else "सहायक का नाम बदलें", color = colors.textPrimary) },
            text = {
                NovaTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    placeholder = if (isEnglishUi) "Enter your preferred name" else "अपना पसंदीदा नाम लिखें"
                )
            },
            confirmButton = {
                NovaButton(
                    text = if (isEnglishUi) "Save" else "सेव करें",
                    onClick = {
                        appState.applyAssistantName(context, nameInput)
                        showNameDialog = false
                    }
                )
            },
            dismissButton = {
                NovaButton(
                    text = if (isEnglishUi) "Cancel" else "रद्द करें",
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
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text(if (expanded) "−" else "+", color = colors.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
