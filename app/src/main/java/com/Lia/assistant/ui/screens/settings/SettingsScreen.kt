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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import `in`.shraddha.ai.future.WellbeingSettingsProposalHandoff
import `in`.shraddha.ai.link.DeviceLinkManager
import com.Lia.assistant.voice.ConversationMemory
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.operator.VoiceToolActionJournal
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.PawariDialectProfile
import com.Lia.assistant.data.PersonalityRepository
import com.Lia.assistant.data.PawariPhrasebook
import com.Lia.assistant.data.PawariCorpusRegistry
import com.Lia.assistant.data.PawariReferenceLexicon
import com.Lia.assistant.data.PawariGyandeepLexicon
import com.Lia.assistant.data.PawariFolkLiterature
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
import com.Lia.assistant.ui.theme.LiaReferenceTheme

@Composable
fun SettingsScreen(navController: NavController, appState: NovaAppState, modifier: Modifier = Modifier) {
    LiaReferenceTheme { SettingsScreenContent(navController, appState, modifier) }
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
    var pawariProfile by remember { mutableStateOf(PawariDialectProfile.SEONI_MP) }
    var pawariProfileLoaded by remember { mutableStateOf(false) }
    var showPawariLocalityDialog by remember { mutableStateOf(false) }
    var pawariCloudSharing by remember { mutableStateOf(false) }
    var pawariEntryCount by remember { mutableStateOf(0) }
    var showPawariPhraseDialog by remember { mutableStateOf(false) }
    var showPawariReferenceLexiconDialog by remember { mutableStateOf(false) }
    var pawariLexiconQuery by remember { mutableStateOf("") }
    var showPawariPhraseListDialog by remember { mutableStateOf(false) }
    var pawariEntries by remember { mutableStateOf(emptyList<com.Lia.assistant.data.PawariPhrase>()) }
    var pawariSourcePhrase by remember { mutableStateOf("") }
    var pawariLocalPhrase by remember { mutableStateOf("") }
    var pawariPhraseNote by remember { mutableStateOf("") }
    var pawariPhraseSaveMessage by remember { mutableStateOf<String?>(null) }
    var showPawariFolkIntakeDialog by remember { mutableStateOf(false) }
    var showPawariFolkManageDialog by remember { mutableStateOf(false) }
    var pawariFolkGenre by remember { mutableStateOf(PawariFolkLiterature.Genre.FOLK_SONG) }
    var pawariFolkText by remember { mutableStateOf("") }
    var pawariFolkMeaning by remember { mutableStateOf("") }
    var pawariFolkNote by remember { mutableStateOf("") }
    var pawariFolkConsent by remember { mutableStateOf(false) }
    var pawariFolkRecords by remember { mutableStateOf(emptyList<PawariFolkLiterature.IntakeRecord>()) }
    var pawariFolkStatus by remember { mutableStateOf<String?>(null) }
    var pawariConsentRecordPending by remember { mutableStateOf<String?>(null) }
    val pawariBackupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            settingsScope.launch {
                pawariFolkStatus = "Backup restore हो रहा है…"
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        val backupText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            buildString {
                                val buffer = CharArray(8_192)
                                while (true) {
                                    val count = reader.read(buffer)
                                    if (count < 0) break
                                    require(length + count <= 1_100_000) { "Backup file is too large" }
                                    append(buffer, 0, count)
                                }
                            }
                        } ?: error("Backup file could not be opened")
                        PawariFolkLiterature.importContributionsJson(context, pawariProfile, backupText)
                    }
                }
                outcome.onSuccess { result ->
                    val message = "Restore पूरा: ${result.imported} नए, ${result.duplicates} duplicate छोड़े गए। Consent और rights review फिर से जरूरी हैं।"
                    pawariFolkStatus = message
                    pawariFolkRecords = withContext(Dispatchers.IO) {
                        PawariFolkLiterature.contributions(context, pawariProfile)
                    }
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    val message = "Backup restore नहीं हुआ: ${error.localizedMessage ?: "invalid backup"}"
                    pawariFolkStatus = message
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(context) {
        val loaded = withContext(Dispatchers.IO) {
            Triple(
                PersonalityRepository.getPawariProfile(context),
                PawariPhrasebook.isCloudSharingEnabled(context),
                PawariPhrasebook.entries(context, PawariDialectProfile.SEONI_MP).size
            )
        }
        pawariProfile = loaded.first
        pawariProfileLoaded = true
        pawariCloudSharing = loaded.second
        pawariEntryCount = loaded.third
    }
    androidx.compose.runtime.LaunchedEffect(context, pawariProfile) {
        pawariEntryCount = withContext(Dispatchers.IO) {
            PawariPhrasebook.entries(context, pawariProfile).size
        }
    }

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
    var showVoiceActionNotExecutedConfirm by remember { mutableStateOf(false) }
    val wellbeingStore = remember { `in`.shraddha.ai.future.WellbeingCheckInStore(context) }
    val initialWellbeing = remember { wellbeingStore.settings() }
    var wellbeingEnabled by remember { mutableStateOf(initialWellbeing.enabled) }
    var wellbeingActivitySyncEnabled by remember { mutableStateOf(wellbeingStore.isActivitySyncEnabled()) }
    var wellbeingPrimary by remember { mutableStateOf(initialWellbeing.primaryNumber) }
    var wellbeingAlternate by remember { mutableStateOf(initialWellbeing.alternateNumber) }
    var wellbeingCallerDevice by remember { mutableStateOf(initialWellbeing.callerDeviceId) }
    var wellbeingThreshold by remember { mutableStateOf(initialWellbeing.thresholdHours.toString()) }
    var wellbeingQuietStart by remember { mutableStateOf(String.format(java.util.Locale.US, "%02d:%02d", initialWellbeing.quietStartMinutes / 60, initialWellbeing.quietStartMinutes % 60)) }
    var wellbeingQuietEnd by remember { mutableStateOf(String.format(java.util.Locale.US, "%02d:%02d", initialWellbeing.quietEndMinutes / 60, initialWellbeing.quietEndMinutes % 60)) }
    var showWellbeingDialog by remember { mutableStateOf(false) }
    var wellbeingError by remember { mutableStateOf<String?>(null) }
    var wellbeingPairedDevices by remember { mutableStateOf(DeviceLinkManager.pairedDevices()) }
    var wellbeingSyncStatus by remember { mutableStateOf<String?>(null) }
    val pendingWellbeingProposal = WellbeingSettingsProposalHandoff.pendingProposal.value
    DisposableEffect(lifecycleOwner, voiceActionJournal) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val refreshed = voiceActionJournal.latestResult()
                voiceActionEntry = refreshed.getOrNull()
                voiceActionError = refreshed.exceptionOrNull()?.localizedMessage
                wellbeingPairedDevices = DeviceLinkManager.pairedDevices()
                wellbeingActivitySyncEnabled = wellbeingStore.isActivitySyncEnabled()
                wellbeingEnabled = wellbeingStore.settings().enabled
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
                    contentDescription = "Back",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = "Settings",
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
                        text = "Assistant: ${appState.assistantName} (${appState.personality.displayName})",
                        fontSize = 13.sp,
                        color = colors.textSecondary
                    )
                }
            }
        }

        // Shraddha AI settings, grouped around its own design system and capabilities.
        SettingsGroupHeader(
            title = "Personality",
            expanded = expandedSettingsGroup == "Personality",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Personality") null else "Personality" }
        )
        if (expandedSettingsGroup == "Personality") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Assistant Name",
                    subtitle = appState.assistantName,
                    icon = Icons.Default.Mic,
                    onClick = {
                        nameInput = appState.assistantName
                        showNameDialog = true
                    }
                )
                NovaSettingsRow(
                    title = "Personality",
                    subtitle = appState.personality.displayName,
                    icon = Icons.Default.Person,
                    value = appState.personality.icon,
                    onClick = { navController.navigate("personality") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "Voice & Language",
            expanded = expandedSettingsGroup == "Voice & Language",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Voice & Language") null else "Voice & Language" }
        )
        if (expandedSettingsGroup == "Voice & Language") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Spoken Language",
                    subtitle = "${appState.language.displayName} • ${appState.language.description}",
                    icon = Icons.Default.Language,
                    onClick = {
                        val nextLang = when (appState.language) {
                            LanguagePreference.AUTO -> LanguagePreference.HINDI
                            LanguagePreference.HINDI -> LanguagePreference.HINGLISH
                            LanguagePreference.HINGLISH -> LanguagePreference.ENGLISH
                            LanguagePreference.ENGLISH -> LanguagePreference.MARATHI
                            LanguagePreference.MARATHI -> LanguagePreference.SANSKRIT
                            LanguagePreference.SANSKRIT -> LanguagePreference.PAWARI
                            LanguagePreference.PAWARI -> LanguagePreference.AUTO
                        }
                        appState.applyLanguage(context, nextLang)
                        // Apply language changes to an already-running live voice session.
                        VoiceSessionManager.refreshInstructions(context)
                    }
                )
                if (appState.language == LanguagePreference.PAWARI) {
                    NovaSettingsRow(
                        title = "Pawari Locality",
                        subtitle = pawariProfile.displayName + " • 36 कुल परमार/पंवार समाज की पोवारी",
                        icon = Icons.Default.Language,
                        onClick = { showPawariLocalityDialog = true }
                    )
                    NovaSettingsRow(
                        title = "Powari stories — 48 texts / 50 audio",
                        subtitle = "Open Bible Stories • 48 text stories / 50 audio tracks • variety needs local review",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("open-bible-stories-powari")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "पोवारी हाना — कहावत संग्रह",
                        subtitle = "छायाबाई सुरेंद्र पारधी • public listing; reuse permission required",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("powari-hana-chhayabai-paradhi")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Powari शब्दकोश — historical + ज्ञानदीप",
                        subtitle = "Historical candidates और पवारी ज्ञानदीप के शब्द, विलोम, पर्यायवाची • स्थानीय समीक्षा बाकी",
                        icon = Icons.Default.Language,
                        onClick = {
                            pawariLexiconQuery = ""
                            showPawariReferenceLexiconDialog = true
                        }
                    )
                    NovaSettingsRow(
                        title = "Free Powari community dictionary",
                        subtitle = "LanguageKnow • 60 entries • historical source, attribution required",
                        icon = Icons.Default.Language,
                        onClick = {
                            runCatching {
                                context.startActivity(android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(PawariReferenceLexicon.SOURCE_URL)
                                ))
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Powari story audio — 50 recordings",
                        subtitle = "Open Bible Stories • free CC BY-SA 4.0 • listen online",
                        icon = Icons.Default.RecordVoiceOver,
                        onClick = {
                            PawariCorpusRegistry.get("open-bible-stories-powari-audio")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "पवारी ज्ञानदीप — डॉ. ज्ञानेश्वर बापुजी टेंभरे",
                        subtitle = "व्याकरण, लोकसाहित्य और शब्दकोश • विदर्भ–महाकौशल का पवार समाज",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("pawari-gyandeep-d-b-tembhare")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "पोवारी धरोहर — 36 कुल पंवार समाज",
                        subtitle = "Rishi Bisen • Balaghat, Seoni, Gondia, Bhandara • free reading listing",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("powari-dharohar-rishi-bisen")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Devghar — 24 Balaghat Powari stories",
                        subtitle = "Rishi Bisen • free ebook listing • copyright reuse permission required",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("devghar-powari-stories")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Official Powari text corpus (CIIL / LDC-IL)",
                        subtitle = "Pawari/Powari is listed in the national parallel corpus • request/licence required",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("ldcil-mtpc-1501")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Seoni Pawari dictionary",
                        subtitle = "Open creator's dictionary source • permission required before importing",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("seoni-pawari-dictionary")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Balaghat Powari books and stories",
                        subtitle = "Open Powari literature source • copyright permission required",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("balaghat-powari-books")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Powari dictionary and folk literature research",
                        subtitle = "Open research source • verify exact variety and licence",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("powari-shodh-patrika")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Project Vaani — MP speech data",
                        subtitle = "Pawari is listed for MP • verify Balaghat/Seoni variety and dataset licence",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("project-vaani-mp")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "CIIL National Tape Archive",
                        subtitle = "Search historical word lists, grammar and recordings • access/rights required",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("ciil-national-tape-archive")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Balaghat district language reference",
                        subtitle = "Government report lists Pawari in Balaghat • geographic evidence only",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("balaghat-district-language-reference")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Submit Powari material to CIIL / SPPEL",
                        subtitle = "Community archive contribution route • ask CIIL about review and rights",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("ciil-sppel-community-archive")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "AdiVaani community documentation",
                        subtitle = "Ask about adding Balaghat–Seoni Powari • no live Powari dataset confirmed",
                        icon = Icons.Default.Language,
                        onClick = {
                            PawariCorpusRegistry.get("adivaani-community-partnership")?.let { resource ->
                                runCatching {
                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(resource.url)))
                                }
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Contribute a Pawari phrase correction",
                        subtitle = "Add a phrase supplied or corrected by a local speaker",
                        icon = Icons.Default.Language,
                        onClick = {
                            pawariSourcePhrase = ""
                            pawariLocalPhrase = ""
                            pawariPhraseNote = ""
                            pawariPhraseSaveMessage = null
                            showPawariPhraseDialog = true
                        }
                    )
                    NovaSettingsRow(
                        title = "Contribute Powari folk literature",
                        subtitle = "गीत, कथा, मुहावरा, कहावत या पहेली • केवल स्थानीय वक्ता की सामग्री",
                        icon = Icons.Default.Language,
                        onClick = {
                            pawariFolkText = ""
                            pawariFolkMeaning = ""
                            pawariFolkNote = ""
                            pawariFolkConsent = false
                            pawariFolkStatus = null
                            showPawariFolkIntakeDialog = true
                        }
                    )
                    NovaSettingsRow(
                        title = "Manage local Powari contributions",
                        subtitle = "Review status देखें या इस क्षेत्र की निजी सामग्री हटाएँ",
                        icon = Icons.Default.Language,
                        onClick = {
                            settingsScope.launch {
                                pawariFolkRecords = withContext(Dispatchers.IO) {
                                    PawariFolkLiterature.contributions(context, pawariProfile)
                                }
                                showPawariFolkManageDialog = true
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Export local Powari contributions",
                        subtitle = "इस क्षेत्र का निजी JSON backup शेयर करें • कोई automatic upload नहीं",
                        icon = Icons.Default.Security,
                        onClick = {
                            val backup = PawariFolkLiterature.exportContributionsJson(context, pawariProfile)
                            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(android.content.Intent.EXTRA_SUBJECT, "Powari contributions — " + pawariProfile.displayName)
                                putExtra(android.content.Intent.EXTRA_TEXT, backup)
                            }
                            runCatching {
                                context.startActivity(android.content.Intent.createChooser(shareIntent, "Share Powari backup"))
                            }.onFailure {
                                pawariFolkStatus = "Backup share नहीं खुला: " + (it.localizedMessage ?: "unknown error")
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Import local Powari backup",
                        subtitle = "JSON backup चुनें • locality मिलान अनिवार्य • imported approval हटेगा",
                        icon = Icons.Default.Security,
                        onClick = {
                            if (pawariProfileLoaded) {
                                pawariBackupImportLauncher.launch(arrayOf("application/json", "text/plain"))
                            } else {
                                android.widget.Toast.makeText(context, "पहले Powari क्षेत्र की सेटिंग लोड होने दें।", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Manage Pawari phrase corrections",
                        subtitle = "${pawariEntryCount} saved for ${pawariProfile.displayName} • remove incorrect entries",
                        icon = Icons.Default.Language,
                        onClick = {
                            settingsScope.launch {
                                pawariEntries = withContext(Dispatchers.IO) {
                                    PawariPhrasebook.entries(context, pawariProfile)
                                }
                                showPawariPhraseListDialog = true
                            }
                        }
                    )
                    NovaSettingsRow(
                        title = "Share Pawari phrase corrections with cloud AI",
                        subtitle = if (pawariCloudSharing) "On • speaker-corrected phrases may be included in live voice and text-chat prompts" else "Off • phrase corrections stay on this phone",
                        icon = Icons.Default.Security,
                        onClick = {
                            val next = !pawariCloudSharing
                            settingsScope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    PawariPhrasebook.setCloudSharingEnabled(context, next)
                                }
                                if (saved) {
                                    pawariCloudSharing = next
                                    VoiceSessionManager.refreshInstructions(context)
                                }
                            }
                        }
                    )
                }
                NovaSettingsRow(
                    title = "${appState.assistantName} Voice Engine",
                    subtitle = if (appState.language == LanguagePreference.PAWARI) "Pawari-specific TTS is not verified; voice output depends on the selected live backend" else "Custom Hindi-English voice • backend setup required",
                    icon = Icons.Default.RecordVoiceOver,
                    onClick = {
                        android.widget.Toast.makeText(
                            context,
                            if (appState.language == LanguagePreference.PAWARI) "Dedicated Pawari TTS is not available yet. Do not treat Hindi/Marathi voices as verified Pawari." else "Configure a licensed Hindi-English voice model at SHRADDHA_TTS_URL on your secure backend.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                )
                NovaSettingsRow(
                    title = "Live Voice Backend",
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
            title = "Chats & Memory",
            expanded = expandedSettingsGroup == "Chats & Memory",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Chats & Memory") null else "Chats & Memory" }
        )
        if (expandedSettingsGroup == "Chats & Memory") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Encrypted Conversation Memory",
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

        if (voiceActionError != null || voiceActionEntry?.state in setOf("EXECUTING", "FAILED", "UNCERTAIN")) {
            NovaSectionHeader(title = "Voice Action Recovery")
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    Text(
                        text = voiceActionError ?: "A previous voice action may not have a confirmed result.",
                        color = if (voiceActionError != null) colors.error else colors.textPrimary,
                        fontSize = 13.sp
                    )
                    voiceActionEntry?.takeIf { it.state in setOf("EXECUTING", "FAILED", "UNCERTAIN") }?.let { entry ->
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
                        Spacer(modifier = Modifier.height(6.dp))
                        NovaButton(
                            text = "I checked — action did not happen",
                            onClick = { showVoiceActionNotExecutedConfirm = true },
                            type = NovaButtonType.TEXT,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        NovaSectionHeader(title = "Universal Command Automation")
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Task Recovery & Verification",
                    subtitle = "Review interrupted actions, verify results, or cancel pending steps",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("command_recovery") }
                )
            }
        }

        SettingsGroupHeader(
            title = "Look & Feel",
            expanded = expandedSettingsGroup == "Look & Feel",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Look & Feel") null else "Look & Feel" }
        )
        if (expandedSettingsGroup == "Look & Feel") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Home Screen Design",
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
                    title = "Assistant Picture & Profile",
                    subtitle = "Change the ${appState.assistantName} avatar and profile details",
                    icon = Icons.Default.Person,
                    onClick = { navController.navigate("profile") }
                )
                NovaSettingsRow(
                    title = "3D Orb Style",
                    subtitle = appState.orbStyle,
                    icon = Icons.Default.ColorLens,
                    onClick = { navController.navigate("orb_style") }
                )
                NovaSettingsRow(
                    title = "Theme Mode",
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
                    title = "Reduced Motion",
                    subtitle = "Minimize particle and parallax motion",
                    icon = Icons.Default.Animation,
                    switch = appState.reducedMotion,
                    onCheckedChange = { appState.applyReducedMotion(context, it) }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "Connections",
            expanded = expandedSettingsGroup == "Connections",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Connections") null else "Connections" }
        )
        if (expandedSettingsGroup == "Connections") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "API Keys",
                    subtitle = "Create and securely add keys for Gemini, OpenAI, Groq, Claude and Perplexity",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("api_keys") }
                )
                NovaSettingsRow(
                    title = "AI Provider",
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
                    title = "Prefer Offline Model in Chat",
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
                    title = "Allow Online AI",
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
                    title = "Device Permissions",
                    subtitle = "Microphone, Contacts, Camera and Calls",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("permissions") }
                )
                AccessibilitySettingsRow()
            }
        }

        }

        SettingsGroupHeader(
            title = "Main Brain • API Cost Control",
            expanded = expandedSettingsGroup == "Main Brain • API Cost Control",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Main Brain • API Cost Control") null else "Main Brain • API Cost Control" }
        )
        if (expandedSettingsGroup == "Main Brain • API Cost Control") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Monthly API Spend Limit",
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
            title = "Privacy & Security",
            expanded = expandedSettingsGroup == "Privacy & Security",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Privacy & Security") null else "Privacy & Security" }
        )
        if (expandedSettingsGroup == "Privacy & Security") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "On-device Screen Reading",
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
                    title = "Privacy Center",
                    subtitle = "Review privacy information and controls",
                    icon = Icons.Default.Security,
                    onClick = { navController.navigate("privacy") }
                )
                NovaSettingsRow(
                    title = "Windows proactive return nudges",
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
            title = "Broadcast & Voice Rooms",
            expanded = expandedSettingsGroup == "Broadcast & Voice Rooms",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Broadcast & Voice Rooms") null else "Broadcast & Voice Rooms" }
        )
        if (expandedSettingsGroup == "Broadcast & Voice Rooms") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "Open Live Voice",
                    subtitle = "Start a voice session • mute or end it anytime",
                    icon = Icons.Default.VolumeUp,
                    onClick = { navController.navigate("voice") }
                )
                NovaSettingsRow(
                    title = "WhatsApp, SMS & Calls",
                    subtitle = "Review and confirm messages or open the phone dialer",
                    icon = Icons.Default.Call,
                    onClick = { navController.navigate("communication_hub") }
                )
            }
        }

        }

        SettingsGroupHeader(
            title = "Proactive Companion & SIM Check-in",
            expanded = expandedSettingsGroup == "Proactive Companion & SIM Check-in",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Proactive Companion & SIM Check-in") null else "Proactive Companion & SIM Check-in" }
        )
        if (expandedSettingsGroup == "Proactive Companion & SIM Check-in") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = "Share activity timestamps with paired devices",
                        subtitle = if (wellbeingActivitySyncEnabled) "ON • send and receive encrypted coarse timestamps" else "OFF • activity stays on this device",
                        icon = Icons.Default.Security,
                        switch = wellbeingActivitySyncEnabled,
                        onCheckedChange = { enabled ->
                            if (wellbeingStore.setActivitySyncEnabled(enabled)) wellbeingActivitySyncEnabled = enabled
                        }
                    )
                    NovaSettingsRow(
                        title = "48-hour SIM wellbeing check-in",
                        subtitle = if (wellbeingEnabled) "ON • uses selected Android phone's normal SIM plan" else "OFF • no calls or check-in notifications",
                        icon = Icons.Default.Call,
                        switch = wellbeingEnabled,
                        onClick = { showWellbeingDialog = true },
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                showWellbeingDialog = true
                            } else {
                                wellbeingStore.configure(false, wellbeingPrimary, wellbeingAlternate, wellbeingCallerDevice, thresholdHours = wellbeingThreshold.toIntOrNull() ?: 48)
                                wellbeingEnabled = false
                            }
                        }
                    )
                    Text(
                        "The authorized Android phone opens its system dialer after you tap the notification. You choose the SIM and confirm the call. Carrier charges may apply. AI speech inside a normal SIM call is not enabled.",
                        color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    Text("Share preferences with another online, verified Android phone. It must approve locally; its SIM and calling opt-in are never changed remotely.", color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    wellbeingPairedDevices.filter { !it.online }.forEach { peer ->
                        val lastSeen = wellbeingStore.peerActivityAt(peer.id)
                        val lastSeenText = lastSeen?.let { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(it)) } ?: "no activity timestamp received"
                        Text("${peer.name}: Offline • last known activity: $lastSeenText. Offline telemetry is stale and is not proof of current inactivity.", color = colors.textSecondary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp))
                    }
                    wellbeingPairedDevices.filter { it.online && it.platform.contains("windows", ignoreCase = true) }.forEach { peer ->
                        val lastSeen = wellbeingStore.peerActivityAt(peer.id)
                        val activityLabel = lastSeen?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "no activity timestamp received (sharing may be off)"
                        Text("${peer.name}: Online • last reported activity: $activityLabel", color = colors.textSecondary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp))
                    }
                    wellbeingPairedDevices.filter { it.platform.contains("android", ignoreCase = true) }.forEach { peer ->
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(peer.name, color = colors.textPrimary, fontSize = 13.sp)
                                val lastSeenActivity = wellbeingStore.peerActivityAt(peer.id)
                                val activityLabel = lastSeenActivity?.let {
                                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                        .format(java.util.Date(it))
                                } ?: "No activity timestamp received"
                                Text(
                                    (if (peer.online) "Online" else "Offline • last known activity: $activityLabel") + " • " + peer.id.take(12),
                                    color = colors.textSecondary, fontSize = 10.sp
                                )
                            }
                            if (peer.online) {
                                NovaButton(text = "Share settings", onClick = {
                                    val sent = DeviceLinkManager.sendWellbeingSettingsProposal(peer.id)
                                    wellbeingSyncStatus = if (sent) "Encrypted proposal sent. The other phone must approve it." else "Could not send. Verify peer fingerprint and connection."
                                }, type = NovaButtonType.TEXT)
                            }
                        }
                    }
                    Text(
                        "Offline devices show last-known activity only; missing updates are not treated as proof that a device is active.",
                        color = colors.textSecondary, fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    if (wellbeingSyncStatus != null) Text(wellbeingSyncStatus!!, color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }
        }

        SettingsGroupHeader(
            title = "AI Automation",
            expanded = expandedSettingsGroup == "AI Automation",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "AI Automation") null else "AI Automation" }
        )
        if (expandedSettingsGroup == "AI Automation") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = "Offline Task Handoff",
                        subtitle = "Queue, track and cancel background AI work",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("offline_task_handoff") }
                    )
                    NovaSettingsRow(
                        title = "Library & Plugin Center",
                        subtitle = "Official downloads for OCR, voice, local AI and PC automation libraries",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("plugins") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = "Creation & 3D Tools",
            expanded = expandedSettingsGroup == "Creation & 3D Tools",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "Creation & 3D Tools") null else "Creation & 3D Tools" }
        )
        if (expandedSettingsGroup == "Creation & 3D Tools") {
            NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    NovaSettingsRow(
                        title = "Website / App Builder",
                        subtitle = "Generate and refine a website project",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("forge") }
                    )
                    NovaSettingsRow(
                        title = "YouTube Video Publishing",
                        subtitle = "Upload videos with your own Google OAuth authorization",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("youtube_publisher") }
                    )
                    NovaSettingsRow(
                        title = "CAD / 3D Export",
                        subtitle = "Import OBJ and export OBJ, STL or PLY locally",
                        icon = Icons.Default.Build,
                        onClick = { navController.navigate("cad_export") }
                    )
                }
            }
        }

        SettingsGroupHeader(
            title = "About & Support",
            expanded = expandedSettingsGroup == "About & Support",
            onClick = { expandedSettingsGroup = if (expandedSettingsGroup == "About & Support") null else "About & Support" }
        )
        if (expandedSettingsGroup == "About & Support") {
        NovaGlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column {
                NovaSettingsRow(
                    title = "About ${appState.assistantName}",
                    subtitle = "Version, developer contact and copyright",
                    icon = Icons.Default.Key,
                    onClick = { navController.navigate("about") }
                )
            }
        }
        }

    }

    if (showWellbeingDialog) {
        AlertDialog(
            onDismissRequest = { showWellbeingDialog = false },
            title = { Text("SIM wellbeing check-in") },
            text = {
                Column {
                    Text("After the selected inactivity period, Shraddha will show a check-in notification. Tapping it opens the system dialer on this Android phone. You select the SIM and tap Call to confirm. Carrier charges may apply. Destination numbers are format-checked only; OTP ownership verification is not implemented. Until group-wide caller election/failover exists, enable SIM check-in on only one paired phone.", color = colors.textSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value = wellbeingPrimary, onValueChange = { wellbeingPrimary = it }, label = { Text("Primary destination number") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = wellbeingAlternate, onValueChange = { wellbeingAlternate = it }, label = { Text("Alternate number (optional)") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    val thisPhoneDeviceId = `in`.shraddha.ai.link.DeviceLinkManager.deviceId.orEmpty()
                    Text(
                        if (thisPhoneDeviceId.isBlank()) {
                            "इस फोन को पहले Device Center में pair करें। Caller phone वही Android होना चाहिए जिस पर यह setting enable की जा रही है।"
                        } else {
                            "इस फोन को caller चुना गया है। दूसरे Android फोन से SIM कॉल करवाने के लिए उसी दूसरे फोन पर Shraddha में यह setting enable करें। Paired devices की activity encrypted timestamp से sync होती है।"
                        },
                        color = colors.textSecondary,
                        fontSize = 11.sp
                    )
                    Text("Caller device ID: " + thisPhoneDeviceId.ifBlank { "Not paired" }, color = colors.textSecondary, fontSize = 10.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = wellbeingThreshold, onValueChange = { wellbeingThreshold = it.filter(Char::isDigit).take(3) }, label = { Text("Inactive hours (24–720)") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = wellbeingQuietStart, onValueChange = { wellbeingQuietStart = it.take(5) }, label = { Text("Quiet start (HH:mm)") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = wellbeingQuietEnd, onValueChange = { wellbeingQuietEnd = it.take(5) }, label = { Text("Quiet end (HH:mm)") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    if (wellbeingError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(wellbeingError!!, color = colors.error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                NovaButton(text = "Enable", onClick = {
                    val threshold = wellbeingThreshold.toIntOrNull()
                    val caller = `in`.shraddha.ai.link.DeviceLinkManager.deviceId.orEmpty()
                    val quietStart = `in`.shraddha.ai.future.WellbeingCheckInPolicy.parseQuietTime(wellbeingQuietStart)
                    val quietEnd = `in`.shraddha.ai.future.WellbeingCheckInPolicy.parseQuietTime(wellbeingQuietEnd)
                    val saved = threshold != null && quietStart != null && quietEnd != null && caller.isNotBlank() && wellbeingStore.configure(
                        enabled = true,
                        primaryNumber = wellbeingPrimary,
                        alternateNumber = wellbeingAlternate,
                        callerDeviceId = caller,
                        thresholdHours = threshold,
                        quietStartMinutes = quietStart,
                        quietEndMinutes = quietEnd
                    )
                    if (saved && wellbeingPrimary.isNotBlank()) {
                        wellbeingEnabled = true
                        wellbeingCallerDevice = caller
                        wellbeingError = null
                        showWellbeingDialog = false
                    } else {
                        wellbeingError = "Enter a valid primary number and inactivity period. Pair this phone before enabling."
                    }
                })
            },
            dismissButton = {
                NovaButton(text = "Cancel", onClick = { showWellbeingDialog = false }, type = NovaButtonType.TEXT)
            },
            containerColor = colors.surfaceRaised
        )
    }

    if (pendingWellbeingProposal != null) {
        AlertDialog(
            onDismissRequest = { WellbeingSettingsProposalHandoff.clear() },
            title = { Text("Review paired-phone settings") },
            text = { Column {
                Text("Verified device " + pendingWellbeingProposal.sourceDeviceId.take(16) + " proposes settings. Nothing changes until approval.")
                Text("Primary: " + pendingWellbeingProposal.primaryNumber)
                Text("Alternate: " + pendingWellbeingProposal.alternateNumber.ifBlank { "Not set" })
                Text("Inactivity: " + pendingWellbeingProposal.thresholdHours + " hours")
                Text("Quiet hours (minutes after midnight): " + pendingWellbeingProposal.quietStartMinutes + "–" + pendingWellbeingProposal.quietEndMinutes)
                Text("Your local enable/disable choice and SIM caller identity will not change.", color = colors.textSecondary, fontSize = 11.sp)
            } },
            confirmButton = { NovaButton(text = "Approve", onClick = {
                val local = wellbeingStore.settings()
                val localId = DeviceLinkManager.deviceId.orEmpty()
                val accepted = wellbeingStore.configure(local.enabled, pendingWellbeingProposal.primaryNumber, pendingWellbeingProposal.alternateNumber, localId, pendingWellbeingProposal.thresholdHours, pendingWellbeingProposal.quietStartMinutes, pendingWellbeingProposal.quietEndMinutes)
                if (accepted) {
                    wellbeingPrimary = pendingWellbeingProposal.primaryNumber
                    wellbeingAlternate = pendingWellbeingProposal.alternateNumber
                    wellbeingThreshold = pendingWellbeingProposal.thresholdHours.toString()
                    wellbeingQuietStart = String.format(java.util.Locale.US, "%02d:%02d", pendingWellbeingProposal.quietStartMinutes / 60, pendingWellbeingProposal.quietStartMinutes % 60)
                    wellbeingQuietEnd = String.format(java.util.Locale.US, "%02d:%02d", pendingWellbeingProposal.quietEndMinutes / 60, pendingWellbeingProposal.quietEndMinutes % 60)
                    wellbeingCallerDevice = localId
                    wellbeingSyncStatus = "Approved. Local calling consent was preserved."
                    WellbeingSettingsProposalHandoff.clear()
                } else wellbeingSyncStatus = "Could not apply the proposed settings."
            }) },
            dismissButton = { NovaButton(text = "Reject", onClick = { WellbeingSettingsProposalHandoff.clear() }, type = NovaButtonType.TEXT) },
            containerColor = colors.surfaceRaised
        )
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
            confirmButton = { NovaButton(text = "Done", onClick = { showHomeDesignDialog = false }) }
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
                NovaButton(text = "Cancel", type = NovaButtonType.TEXT, onClick = { showDeleteConversationCloudConfirm = false })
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
                        onValueChange = { gatewayUrlInput = it.take(500) },
                        placeholder = VoiceGatewaySettings.DEFAULT_BASE_URL
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = gatewayUsernameInput,
                        onValueChange = { gatewayUsernameInput = it.take(80) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Login username") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = gatewayPasswordInput,
                        onValueChange = { gatewayPasswordInput = it.take(256) },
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(
                        text = if (gatewayTesting) "Testing…" else "Test Backend",
                        type = NovaButtonType.SECONDARY,
                        enabled = !gatewayTesting,
                        onClick = {
                            if (!gatewayTesting) {
                                val baseUrl = gatewayUrlInput
                                val username = gatewayUsernameInput
                                val password = gatewayPasswordInput
                                gatewayPasswordInput = ""
                                gatewayTesting = true
                                gatewaySaveError = null
                                gatewayTestStatus = "Signing in and checking the HTTPS backend and server-side Gemini API configuration…"
                                settingsScope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        VoiceGatewaySettings.login(context, baseUrl, username, password)
                                    }
                                    if (saved.isFailure) {
                                        gatewaySaveError = saved.exceptionOrNull()?.localizedMessage ?: "Could not save backend settings"
                                        gatewayTesting = false
                                    } else {
                                        gatewayConfigured = true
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
                        }
                    )
                    NovaButton(
                        text = if (gatewayTesting) "Saving…" else "Save",
                        enabled = !gatewayTesting,
                        onClick = {
                            val baseUrl = gatewayUrlInput
                            val username = gatewayUsernameInput
                            val password = gatewayPasswordInput
                            gatewayPasswordInput = ""
                            gatewayTesting = true
                            gatewaySaveError = null
                            gatewayTestStatus = null
                            settingsScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    VoiceGatewaySettings.login(context, baseUrl, username, password)
                                }
                                result.onSuccess {
                                    gatewayConfigured = true
                                    gatewaySaveError = null
                                    gatewayTestStatus = null
                                    showGatewayDialog = false
                                }.onFailure {
                                    gatewaySaveError = it.localizedMessage ?: "Could not save backend settings"
                                }
                                gatewayTesting = false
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
                NovaButton(text = "Save Budget", onClick = {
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
                NovaButton(text = "Close", onClick = { showCostBudgetDialog = false }, type = NovaButtonType.TEXT)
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
                NovaButton(text = "Cancel", onClick = { showVoiceActionConfirm = false }, type = NovaButtonType.TEXT)
            }
        )
    }

    if (showVoiceActionNotExecutedConfirm) {
        AlertDialog(
            onDismissRequest = { showVoiceActionNotExecutedConfirm = false },
            title = { Text("Confirm action was not executed") },
            text = { Text("Have you personally inspected the target app and confirmed that the action did not happen? This marks the old action blocked; it does not retry it. You may issue a new command yourself afterward.") },
            confirmButton = {
                NovaButton(text = "Yes, it did not happen", onClick = {
                    showVoiceActionNotExecutedConfirm = false
                    val entry = voiceActionEntry
                    if (entry != null && voiceActionJournal.markManuallyNotExecuted(entry.taskId)) {
                        val refreshed = voiceActionJournal.latestResult()
                        voiceActionEntry = refreshed.getOrNull()
                        voiceActionError = refreshed.exceptionOrNull()?.localizedMessage
                    } else {
                        voiceActionError = "Could not save the recovery decision. The previous action remains unresolved."
                    }
                })
            },
            dismissButton = {
                NovaButton(text = "Cancel", onClick = { showVoiceActionNotExecutedConfirm = false }, type = NovaButtonType.TEXT)
            }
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
                    text = "Save",
                    onClick = {
                        appState.applyAssistantName(context, nameInput)
                        showNameDialog = false
                    }
                )
            },
            dismissButton = {
                NovaButton(
                    text = "Cancel",
                    onClick = { showNameDialog = false },
                    type = NovaButtonType.TEXT
                )
            },
            containerColor = colors.surfaceRaised
        )
    }
    if (showPawariReferenceLexiconDialog) {
        val query = pawariLexiconQuery.trim()
        val matches = PawariReferenceLexicon.entries.filter { entry ->
            query.isBlank() || entry.form.contains(query, ignoreCase = true) ||
                entry.meaningHindi.contains(query, ignoreCase = true)
        }
        val gyandeepMatches = PawariGyandeepLexicon.search(query)
        AlertDialog(
            onDismissRequest = { showPawariReferenceLexiconDialog = false },
            title = { Text("Powari शब्द-संग्रह (${matches.size + gyandeepMatches.size} परिणाम)") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "नीचे दो अलग स्रोत हैं: ऐतिहासिक candidates और पवारी ज्ञानदीप (2021) का दिया हुआ अंश। दोनों को अभी Balaghat, Seoni, Gondia या Bhandara के स्थानीय वक्ताओं से सत्यापित करना बाकी है।",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = pawariLexiconQuery,
                        onValueChange = { pawariLexiconQuery = it.take(80) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Search word or Hindi meaning") },
                        singleLine = true
                    )
                    Text("ऐतिहासिक संदर्भ शब्द", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    matches.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(entry.form, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            Text(entry.meaningHindi, color = colors.textSecondary)
                        }
                    }
                    Text("पवारी ज्ञानदीप — ${PawariGyandeepLexicon.entries.size} पुस्तक-स्रोत candidates", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text("व्याकरण संदर्भ: ${PawariGyandeepLexicon.GRAMMAR_SUMMARY}", color = colors.textSecondary, fontSize = 11.sp)
                    Text("पुस्तक का उदाहरण: ${PawariGyandeepLexicon.GRAMMAR_SAMPLE} — ${PawariGyandeepLexicon.GRAMMAR_SAMPLE_HINDI}", color = colors.textSecondary, fontSize = 11.sp)
                    Text("लोकसाहित्य सूची — अभी विधाओं का संदर्भ, मूल गीत/कथा/कहावतें आयात नहीं की गईं", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    PawariFolkLiterature.catalogue.forEach { genre ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(genre.displayName, color = colors.textPrimary, fontWeight = FontWeight.Medium)
                            Text(genre.intakeHint, color = colors.textSecondary, fontSize = 10.sp)
                        }
                    }
                    Text("श्रेणी: व्यवसाय/भूमिका, स्थान/प्रकृति, विलोम और पर्यायवाची। OCR में संदिग्ध रूप शामिल नहीं किए गए हैं।", color = colors.textSecondary, fontSize = 11.sp)
                    gyandeepMatches.forEach { entry ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.form, color = colors.textPrimary, modifier = Modifier.weight(1f))
                                Text(entry.meaningHindi, color = colors.textSecondary)
                            }
                            Text(
                                entry.category.displayName + if (entry.relatedForm.isNotBlank()) " • ${entry.relatedForm}" else "",
                                color = colors.textSecondary,
                                fontSize = 10.sp
                            )
                        }
                    }
                    Text(
                        "Historical source: ${PawariReferenceLexicon.SOURCE_CREDIT}",
                        color = colors.textSecondary,
                        fontSize = 10.sp
                    )
                    Text(
                        "Book source: ${PawariGyandeepLexicon.SOURCE_TITLE}, ${PawariGyandeepLexicon.SOURCE_PAGES}. ${PawariGyandeepLexicon.REVIEW_STATUS}.",
                        color = colors.textSecondary,
                        fontSize = 10.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showPawariReferenceLexiconDialog = false }) { Text("Close") }
            }
        )
    }
    if (showPawariFolkIntakeDialog) {
        AlertDialog(
            onDismissRequest = { showPawariFolkIntakeDialog = false },
            title = { Text("स्थानीय पोवारी लोकसाहित्य योगदान") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("क्षेत्र: ${pawariProfile.displayName}. सामग्री केवल इसी क्षेत्र के लिए निजी रूप से इस फोन में सेव होगी।")
                    Text("विधा: ${pawariFolkGenre.displayName}")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            val genres = PawariFolkLiterature.catalogue
                            val index = genres.indexOf(pawariFolkGenre)
                            pawariFolkGenre = genres[(index + 1) % genres.size]
                        }) { Text("विधा बदलें") }
                    }
                    OutlinedTextField(
                        value = pawariFolkText,
                        onValueChange = { pawariFolkText = it.take(2_000) },
                        label = { Text("मूल पोवारी सामग्री") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                    OutlinedTextField(
                        value = pawariFolkMeaning,
                        onValueChange = { pawariFolkMeaning = it.take(2_000) },
                        label = { Text("हिंदी अर्थ / उत्तर (वैकल्पिक)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pawariFolkNote,
                        onValueChange = { pawariFolkNote = it.take(500) },
                        label = { Text("वक्ता / गाँव / प्रसंग का नोट (वैकल्पिक)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = pawariFolkConsent, onCheckedChange = { pawariFolkConsent = it })
                        Text("मेरे पास इस सामग्री को इस डिवाइस पर निजी रूप से दर्ज करने की अनुमति है।")
                    }
                    Text("AI में उपयोग के लिए अलग स्थानीय वक्ता-पुष्टि और लिखित अधिकार समीक्षा जरूरी है। यह फॉर्म सामग्री को सार्वजनिक या AI-approved नहीं बनाता।", color = colors.textSecondary, fontSize = 12.sp)
                    pawariFolkStatus?.let { Text(it, color = colors.textSecondary) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    settingsScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            PawariFolkLiterature.addContribution(
                                context,
                                PawariFolkLiterature.IntakeRecord(
                                    genre = pawariFolkGenre,
                                    localityId = pawariProfile.id,
                                    originalText = pawariFolkText,
                                    HindiMeaningOrAnswer = pawariFolkMeaning,
                                    contributorNote = pawariFolkNote,
                                    consentRecorded = pawariFolkConsent
                                )
                            )
                        }
                        pawariFolkStatus = if (saved) "योगदान इस फोन में निजी रूप से सेव हुआ।" else "सेव नहीं हुआ। मूल सामग्री और अनुमति की जाँच करें।"
                        if (saved) {
                            pawariFolkRecords = withContext(Dispatchers.IO) {
                                PawariFolkLiterature.contributions(context, pawariProfile)
                            }
                        }
                    }
                }) { Text("Save privately") }
            },
            dismissButton = {
                TextButton(onClick = { showPawariFolkIntakeDialog = false }) { Text("Close") }
            }
        )
    }
    if (showPawariFolkManageDialog) {
        AlertDialog(
            onDismissRequest = { showPawariFolkManageDialog = false },
            title = { Text("स्थानीय योगदान — ${pawariProfile.displayName}") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (pawariFolkRecords.isEmpty()) {
                        Text("इस क्षेत्र के लिए अभी कोई निजी योगदान सेव नहीं है।")
                    } else {
                        pawariFolkRecords.forEachIndexed { index, record ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(record.genre.displayName, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                Text(record.originalText, color = colors.textPrimary)
                                if (record.HindiMeaningOrAnswer.isNotBlank()) Text(record.HindiMeaningOrAnswer, color = colors.textSecondary)
                                Text("Record: " + record.recordId.take(8) + " • " + android.text.format.DateFormat.getDateFormat(context).format(java.util.Date(record.createdAtEpochMs)), color = colors.textSecondary, fontSize = 10.sp)
                                Text(record.reviewState.label, color = colors.textSecondary, fontSize = 11.sp)
                                Text("सहमति: ${if (record.consentRecorded) "हाँ" else "नहीं"} • अधिकार: ${if (record.rightsCleared) "पुष्ट" else "लंबित"}", color = colors.textSecondary, fontSize = 11.sp)
                                if (record.sourceRecordId.isNotBlank() && !record.consentRecorded) {
                                    TextButton(onClick = { pawariConsentRecordPending = record.recordId }) {
                                        Text("अलग से प्राप्त वक्ता-सहमति की पुष्टि करें")
                                    }
                                }
                            }
                            if (index != pawariFolkRecords.lastIndex) androidx.compose.material3.HorizontalDivider()
                        }
                    }
                    TextButton(onClick = {
                        settingsScope.launch {
                            val cleared = withContext(Dispatchers.IO) {
                                PawariFolkLiterature.clearContributions(context, pawariProfile)
                            }
                            if (cleared) pawariFolkRecords = emptyList()
                        }
                    }) { Text("इस क्षेत्र का पूरा निजी संग्रह हटाएँ") }
                }
            },
            confirmButton = { TextButton(onClick = { showPawariFolkManageDialog = false }) { Text("Close") } }
        )
    }
    if (pawariConsentRecordPending != null) {
        AlertDialog(
            onDismissRequest = { pawariConsentRecordPending = null },
            title = { Text("वक्ता की सहमति की पुष्टि") },
            text = {
                Text("केवल तभी पुष्टि करें जब आपने मूल योगदानकर्ता से इस सामग्री को इस ऐप में निजी रूप से रखने और समीक्षा करने की स्पष्ट अनुमति अलग से प्राप्त कर ली हो। इससे कॉपीराइट/उपयोग-अधिकार स्वीकृत नहीं होंगे और सामग्री AI prompt में शामिल नहीं होगी।")
            },
            confirmButton = {
                TextButton(onClick = {
                    val recordId = pawariConsentRecordPending
                    pawariConsentRecordPending = null
                    if (recordId != null) settingsScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            PawariFolkLiterature.confirmImportedContributorConsent(
                                context, pawariProfile, recordId, confirmed = true
                            )
                        }
                        if (saved) {
                            pawariFolkRecords = withContext(Dispatchers.IO) {
                                PawariFolkLiterature.contributions(context, pawariProfile)
                            }
                            pawariFolkStatus = "सहमति की पुनः पुष्टि सेव हुई; उपयोग-अधिकार और स्थानीय समीक्षा अभी लंबित हैं।"
                        }
                    }
                }) { Text("मैंने अनुमति प्राप्त की है") }
            },
            dismissButton = {
                TextButton(onClick = { pawariConsentRecordPending = null }) { Text("रद्द करें") }
            }
        )
    }
    if (showPawariPhraseListDialog) {
        AlertDialog(
            onDismissRequest = { showPawariPhraseListDialog = false },
            title = { Text("Saved Pawari corrections") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (pawariEntries.isEmpty()) {
                        Text("No speaker corrections are saved for ${pawariProfile.displayName}.")
                    } else {
                        pawariEntries.forEach { entry ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.sourceText, color = colors.textPrimary)
                                    Text(entry.pawariText, color = colors.textSecondary)
                                    if (entry.note.isNotBlank()) Text(entry.note, color = colors.textSecondary, fontSize = 12.sp)
                                }
                                TextButton(onClick = {
                                    settingsScope.launch {
                                        val removed = withContext(Dispatchers.IO) {
                                            PawariPhrasebook.removeSpeakerCorrection(context, pawariProfile, entry.sourceText)
                                        }
                                        if (removed) {
                                            pawariEntries = withContext(Dispatchers.IO) {
                                                PawariPhrasebook.entries(context, pawariProfile)
                                            }
                                            pawariEntryCount = pawariEntries.size
                                            VoiceSessionManager.refreshInstructions(context)
                                        }
                                    }
                                }) { Text("Delete") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPawariPhraseListDialog = false }) { Text("Close") } }
        )
    }
    if (showPawariLocalityDialog) {
        val profiles = listOf(
            PawariDialectProfile.BALAGHAT_MP,
            PawariDialectProfile.SEONI_MP,
            PawariDialectProfile.GONDIA_MH,
            PawariDialectProfile.BHANDARA_MH
        )
        AlertDialog(
            onDismissRequest = { showPawariLocalityDialog = false },
            title = { Text("Choose your Powari locality") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "36 कुल परमार/पंवार समाज की पोवारी। अलग-अलग क्षेत्रीय रूपों को आपस में मिलाए बिना रखें।",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    profiles.forEach { profile ->
                        TextButton(
                            onClick = {
                                pawariProfile = profile
                                showPawariLocalityDialog = false
                                settingsScope.launch {
                                    PersonalityRepository.setPawariProfile(context, profile)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                (if (profile == pawariProfile) "✓ " else "") + profile.displayName,
                                color = if (profile == pawariProfile) colors.accent else colors.textPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPawariLocalityDialog = false }) { Text("Close") }
            }
        )
    }
    if (showPawariPhraseDialog) {
        AlertDialog(
            onDismissRequest = { showPawariPhraseDialog = false },
            title = { Text("Contribute local Pawari phrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Only enter wording supplied or verified by a speaker of this 36-kul Parmar/Panwar community in Balaghat, Seoni, Gondia or Bhandara. Keep the selected locality accurate. Entries are saved on this phone.")
                    OutlinedTextField(value = pawariSourcePhrase, onValueChange = { pawariSourcePhrase = it.take(240) }, label = { Text("Meaning / Hindi phrase") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pawariLocalPhrase, onValueChange = { pawariLocalPhrase = it.take(240) }, label = { Text("Pawari phrase (speaker supplied/corrected)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pawariPhraseNote, onValueChange = { pawariPhraseNote = it.take(240) }, label = { Text("Pronunciation / note (optional)") }, modifier = Modifier.fillMaxWidth())
                    pawariPhraseSaveMessage?.let { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    settingsScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            PawariPhrasebook.addSpeakerCorrection(context, pawariProfile, pawariSourcePhrase, pawariLocalPhrase, pawariPhraseNote)
                        }
                        pawariPhraseSaveMessage = if (saved) "Speaker correction saved on this phone." else "Enter both phrases before saving."
                        if (saved) {
                            pawariEntryCount = withContext(Dispatchers.IO) {
                                PawariPhrasebook.entries(context, pawariProfile).size
                            }
                            showPawariPhraseDialog = false
                            VoiceSessionManager.refreshInstructions(context)
                        }
                    }
                }) { Text("Save phrase") }
            },
            dismissButton = { TextButton(onClick = { showPawariPhraseDialog = false }) { Text("Cancel") } }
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
