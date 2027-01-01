package com.Lia.assistant.ui.screens.agents
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.future.BackgroundTaskQueue
import `in`.shraddha.ai.future.CouncilEvidenceStore
import `in`.shraddha.ai.future.CouncilExecutionBudget
import `in`.shraddha.ai.future.MainBrainProviderGateway
import `in`.shraddha.ai.future.ShraddhaIntegrationHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import androidx.compose.foundation.layout.navigationBarsPadding

private const val LAST_COUNCIL_WORK_ID = "council_last_work_id"

@Composable
fun AgentCouncilScreen(
    onBack: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var goal by remember { mutableStateOf("") }
    var configuredProviders by remember { mutableStateOf(emptyList<String>()) }
    var selectedProviders by remember { mutableStateOf(setOf<String>()) }
    var language by remember { mutableStateOf("AUTO") }
    var specialists by remember { mutableStateOf(3f) }
    var maxCalls by remember { mutableStateOf(9f) }
    var callsPerProvider by remember { mutableStateOf(9f) }
    var durationSeconds by remember { mutableStateOf(300f) }
    var workId by remember { mutableStateOf<UUID?>(null) }
    var workInfo by remember { mutableStateOf<WorkInfo?>(null) }
    var workInfoResolved by remember { mutableStateOf(false) }
    var stageEvidence by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var voicePlanSession by remember { mutableStateOf<ShraddhaIntegrationHub.Session?>(null) }
    var voicePlanLoadError by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val providerResult = withContext(Dispatchers.IO) {
            runCatching { MainBrainProviderGateway.configuredProviders(context.applicationContext, preferredProvider = "GEMINI") }
        }
        configuredProviders = providerResult.getOrDefault(emptyList())
        providerResult.exceptionOrNull()?.let { failure ->
            errorMessage = "AI प्रदाता की सुरक्षित API कुंजी नहीं पढ़ी जा सकी: ${failure.localizedMessage ?: failure.javaClass.simpleName}. API कुंजी सेटिंग में जाँचें।"
        }
        selectedProviders = configuredProviders.take(1).toSet()
        val savedId = withContext(Dispatchers.IO) {
            EncryptedFeatureStore(context.applicationContext).get(LAST_COUNCIL_WORK_ID).getOrDefault("")
        }
        workId = runCatching { savedId.takeIf { it.isNotBlank() }?.let(UUID::fromString) }.getOrNull()
        val savedVoicePlan = withContext(Dispatchers.IO) {
            runCatching { ShraddhaIntegrationHub(context = context.applicationContext).current() }
        }
        voicePlanSession = savedVoicePlan.getOrNull()
        voicePlanLoadError = savedVoicePlan.exceptionOrNull()?.localizedMessage.orEmpty()
    }

    DisposableEffect(workId, lifecycleOwner) {
        val id = workId
        if (id == null) {
            workInfo = null
            workInfoResolved = true
            onDispose { }
        } else {
            workInfoResolved = false
            val liveData = WorkManager.getInstance(context.applicationContext).getWorkInfoByIdLiveData(id)
            val observer = Observer<WorkInfo?> { info ->
                workInfo = info
                workInfoResolved = true
            }
            liveData.observe(lifecycleOwner, observer)
            onDispose { liveData.removeObserver(observer) }
        }
    }

    LaunchedEffect(workId, workInfo?.state, workInfo?.progress?.getInt(BackgroundTaskQueue.KEY_PROGRESS_INDEX, 0)) {
        val id = workId ?: return@LaunchedEffect
        val taskId = "bg_" + id.toString().replace("-", "")
        stageEvidence = withContext(Dispatchers.IO) {
            CouncilEvidenceStore(context.applicationContext).readTask(taskId).getOrDefault(emptyList())
                .sortedBy { it.optLong("completedAt", it.optLong("updatedAt", 0L)) }
        }
    }

    val minimumCalls = specialists.toInt() + 4
    val minimumPerProvider = if (selectedProviders.isEmpty()) 1 else
        ((specialists.toInt() + 4) + selectedProviders.size - 1) / selectedProviders.size
    val isRunning = workId != null && (!workInfoResolved || (workInfo != null && workInfo?.state?.isFinished != true))
    val statusColor = when (workInfo?.state) {
        WorkInfo.State.SUCCEEDED -> Color(0xFF58D6A5)
        WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> Color(0xFFFF8585)
        WorkInfo.State.RUNNING -> Color(0xFF52D7F2)
        else -> colors.textSecondary
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky()
            .navigationBarsPadding().imePadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = if (isEnglishUi) "Multi-agent workspace" else "मल्टी-एजेंट कार्यक्षेत्र",
            navigationIcon = {
                androidx.compose.material3.IconButton(onClick = onBack) {
                    androidx.compose.material3.Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (isEnglishUi) "Back" else "वापस",
                        tint = colors.textPrimary
                    )
                }
            }
        )

        if (voicePlanSession != null || voicePlanLoadError.isNotBlank()) {
            NovaGlassCard {
                Text(if (isEnglishUi) "Last voice-planned workflow" else "आख़िरी वॉइस-निर्धारित वर्कफ़्लो", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (voicePlanLoadError.isNotBlank()) {
                    Text((if (isEnglishUi) "Encrypted recovery record could not be opened: " else "एन्क्रिप्टेड रिकवरी रिकॉर्ड नहीं खुला: ") + voicePlanLoadError, color = Color(0xFFFF8585), fontSize = 12.sp)
                } else {
                    val saved = voicePlanSession!!
                    Text(saved.workflow.title, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text((if (isEnglishUi) "Status: " else "स्थिति: ") + "${saved.workflow.status} • " + (if (isEnglishUi) "Step " else "चरण ") + "${saved.workflow.currentStep + 1}/${saved.workflow.steps.size}", color = if (saved.workflow.status.name == "FAILED") Color(0xFFFF8585) else colors.textSecondary, fontSize = 12.sp)
                    Text(saved.workflow.message, color = colors.textSecondary, fontSize = 12.sp)
                    saved.workflow.steps.forEachIndexed { index, step ->
                        Text("${index + 1}. ${step.title} • ${step.risk}", color = colors.textPrimary, fontSize = 12.sp)
                    }
                    Text(if (isEnglishUi) "This restored plan is for review only. Running actions are not automatically replayed when the app restarts." else "यह पुनर्स्थापित योजना केवल समीक्षा के लिए है। ऐप दोबारा शुरू होने पर चल रही कार्रवाई अपने-आप फिर नहीं चलाई जाती।", color = colors.textTertiary, fontSize = 12.sp)
                }
                NovaButton(if (isEnglishUi) "Refresh saved workflow" else "सेव किया गया वर्कफ़्लो रीफ़्रेश करें", onClick = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { ShraddhaIntegrationHub(context = context.applicationContext).current() }
                        }
                        voicePlanSession = result.getOrNull()
                        voicePlanLoadError = result.exceptionOrNull()?.localizedMessage.orEmpty()
                    }
                }, type = NovaButtonType.SECONDARY)
            }
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Agent tools and model library" else "एजेंट टूल और मॉडल लाइब्रेरी", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                if (isEnglishUi) "Open required AI agent libraries and offline voice here. Voice model download and installation status is shown on the Voice screen." else "AI एजेंट के लिए जरूरी libraries और offline voice यहीं से खोलें। Voice model डाउनलोड/इंस्टॉल की स्थिति Voice स्क्रीन पर दिखेगी।",
                color = colors.textSecondary,
                fontSize = 12.sp
            )
            NovaButton(
                text = if (isEnglishUi) "Open AI libraries and downloads" else "AI लाइब्रेरी और डाउनलोड खोलें",
                onClick = onOpenLibrary,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY
            )
            NovaButton(
                text = if (isEnglishUi) "Open voice and offline downloads" else "वॉइस और ऑफलाइन डाउनलोड खोलें",
                onClick = onOpenVoice,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY
            )
        }

        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(Icons.Default.Groups, null, tint = colors.accent)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(if (isEnglishUi) "Shraddha core AI" else "श्रद्धा मुख्य AI", color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(if (isEnglishUi) "Plan → Research → Specialists → Review → Verification" else "योजना → शोध → विशेषज्ञ → समीक्षा → सत्यापन", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(if (isEnglishUi) "Task goal" else "काम का लक्ष्य", color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            NovaTextField(
                value = goal,
                onValueChange = { goal = it.take(2_000) },
                modifier = Modifier.fillMaxWidth().height(112.dp),
                placeholder = if (isEnglishUi) "Describe the task you want Shraddha to complete…" else "श्रद्धा को बताएँ कि कौन-सा काम पूरा करना है…",
                singleLine = false
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text("${goal.length}/2000", color = colors.textTertiary, fontSize = 12.sp)
            }
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "AI providers" else "AI प्रदाता", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            if (configuredProviders.isEmpty()) {
                Text(if (isEnglishUi) "No AI provider API key was found. Add an API key first." else "अभी किसी AI प्रदाता की API key नहीं मिली है। पहले अपनी API key जोड़ें।", color = colors.textSecondary, fontSize = 12.sp)
                NovaButton(if (isEnglishUi) "Open API keys" else "API Keys खोलें", onOpenApiKeys, type = NovaButtonType.SECONDARY)
            } else {
                configuredProviders.forEach { provider ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = provider in selectedProviders,
                            onCheckedChange = { checked ->
                                val next = if (checked) selectedProviders + provider else selectedProviders - provider
                                selectedProviders = next
                                if (next.isNotEmpty()) {
                                    val requiredPerProvider = ((specialists.toInt() + 4) + next.size - 1) / next.size
                                    callsPerProvider = maxOf(callsPerProvider, requiredPerProvider.toFloat())
                                }
                            }
                        )
                        Text(provider, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        Text(if (isEnglishUi) "API key ready" else "API key तैयार", color = Color(0xFF58D6A5), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(if (isEnglishUi) "Selected providers are used in rotation for specialist requests." else "चुने गए प्रदाताओं को विशेषज्ञ अनुरोधों में बारी-बारी से उपयोग किया जाता है।", color = colors.textTertiary, fontSize = 12.sp)
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Execution limits" else "निष्पादन सीमाएँ", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text((if (isEnglishUi) "Specialist agents: " else "विशेषज्ञ एजेंट: ") + specialists.toInt(), color = colors.textPrimary, fontSize = 13.sp)
            Slider(value = specialists, onValueChange = {
                specialists = it
                maxCalls = maxOf(maxCalls, (it.toInt() + 4).toFloat()).coerceAtMost(9f)
                if (selectedProviders.isNotEmpty()) {
                    val requiredPerProvider = ((it.toInt() + 4) + selectedProviders.size - 1) / selectedProviders.size
                    callsPerProvider = maxOf(callsPerProvider, requiredPerProvider.toFloat())
                }
            }, valueRange = 1f..5f, steps = 3)
            Text((if (isEnglishUi) "Total provider calls: " else "कुल प्रदाता अनुरोध: ") + "${maxCalls.toInt()} " + (if (isEnglishUi) "(minimum required: " else "(न्यूनतम आवश्यक: ") + "$minimumCalls)", color = colors.textPrimary, fontSize = 12.sp)
            if (minimumCalls < 9) {
                Slider(
                    value = maxCalls.coerceAtLeast(minimumCalls.toFloat()),
                    onValueChange = { maxCalls = it },
                    valueRange = minimumCalls.toFloat()..9f,
                    steps = (9 - minimumCalls - 1).coerceAtLeast(0)
                )
            } else {
                Text(if (isEnglishUi) "All nine calls are required for five specialists." else "पाँच विशेषज्ञों के लिए सभी नौ अनुरोध आवश्यक हैं।", color = colors.textTertiary, fontSize = 12.sp)
            }
            Text("प्रति प्रदाता अधिकतम अनुरोध: ${callsPerProvider.toInt().coerceAtLeast(minimumPerProvider)} (न्यूनतम आवश्यक: $minimumPerProvider)", color = colors.textPrimary, fontSize = 12.sp)
            if (minimumPerProvider < 9) {
                Slider(
                    value = callsPerProvider.coerceAtLeast(minimumPerProvider.toFloat()),
                    onValueChange = { callsPerProvider = it },
                    valueRange = minimumPerProvider.toFloat()..9f,
                    steps = (9 - minimumPerProvider - 1).coerceAtLeast(0)
                )
            } else {
                Text("चुने गए प्रदाताओं के लिए सभी नौ अनुरोधों की अनुमति आवश्यक है।", color = colors.textTertiary, fontSize = 12.sp)
            }
            Text("समय सीमा: ${durationSeconds.toInt() / 60} मिनट ${durationSeconds.toInt() % 60} सेकंड", color = colors.textPrimary, fontSize = 12.sp)
            Slider(value = durationSeconds, onValueChange = { durationSeconds = it }, valueRange = 30f..600f, steps = 18)
            Text("हर एजेंट का जवाब अधिकतम 9,000 अक्षरों तक सीमित रहेगा।", color = colors.textTertiary, fontSize = 12.sp)
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Response language" else "उत्तर की भाषा", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("AUTO", "Hindi", "English").forEach { option ->
                    FilterChip(
                        selected = language == option,
                        onClick = { language = option },
                        label = { Text(option) }
                    )
                }
            }
        }

        if (errorMessage.isNotBlank()) {
            NovaGlassCard {
                Text(errorMessage, color = Color(0xFFFF9A9A), fontSize = 12.sp)
            }
        }

        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NovaButton(
                text = if (isSubmitting) { if (isEnglishUi) "Starting…" else "शुरू हो रहा है…" } else { if (isEnglishUi) "Start agent team" else "एजेंट टीम शुरू करें" },
                onClick = {
                    if (goal.isBlank()) {
                        errorMessage = if (isEnglishUi) "Enter a task goal first." else "पहले काम का लक्ष्य लिखें।"
                    } else if (selectedProviders.isEmpty()) {
                        errorMessage = if (isEnglishUi) "Select at least one configured AI provider." else "कम से कम एक configured AI provider चुनें।"
                    } else if (isRunning) {
                        errorMessage = if (isEnglishUi) "Complete or cancel the running task first." else "पहले चल रहे task को पूरा या cancel करें।"
                    } else {
                        errorMessage = ""
                        isSubmitting = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    BackgroundTaskQueue.enqueue(
                                        context = context.applicationContext,
                                        goal = goal,
                                        provider = selectedProviders.sorted().joinToString(","),
                                        language = language,
                                        specialistCount = specialists.toInt(),
                                        budget = CouncilExecutionBudget(
                                            maxProviderCalls = maxCalls.toInt().coerceAtLeast(minimumCalls),
                                            maxCallsPerProvider = callsPerProvider.toInt().coerceAtLeast(minimumPerProvider),
                                            maxDurationMs = durationSeconds.toLong() * 1_000L,
                                            maxOutputCharactersPerStage = 9_000
                                        )
                                    )
                                }
                            }
                            result.onSuccess { id ->
                                workId = id
                                EncryptedFeatureStore(context.applicationContext).put(LAST_COUNCIL_WORK_ID, id.toString())
                                    .onFailure { errorMessage = "कार्य शुरू हुआ, लेकिन रिकवरी आईडी सेव नहीं हुई: ${it.message}" }
                            }.onFailure { errorMessage = it.message ?: "एजेंट टीम शुरू नहीं हो सकी।" }
                            isSubmitting = false
                        }
                    }
                },
                enabled = !isSubmitting && !isRunning && configuredProviders.isNotEmpty() && selectedProviders.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            )
            if (isRunning && workId != null) {
                NovaButton(
                    text = if (isEnglishUi) "Cancel" else "रद्द करें",
                    onClick = {
                        workId?.let { BackgroundTaskQueue.cancel(context.applicationContext, it) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
        }

        workInfo?.let { info ->
            NovaGlassCard {
                Text(if (isEnglishUi) "Task status" else "कार्य की स्थिति", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(info.state.name, color = statusColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val role = info.progress.getString(BackgroundTaskQueue.KEY_PROGRESS_ROLE).orEmpty()
                val index = info.progress.getInt(BackgroundTaskQueue.KEY_PROGRESS_INDEX, 0)
                val total = info.progress.getInt(BackgroundTaskQueue.KEY_PROGRESS_TOTAL, 0)
                if (role.isNotBlank() && total > 0) {
                    Text("वर्तमान चरण: $role ($index/$total)", color = colors.textSecondary, fontSize = 12.sp)
                }
                stageEvidence.lastOrNull { it.has("status") && !it.has("output") }?.let { status ->
                    val usage = status.optString("providerUsage")
                    if (usage.isNotBlank()) {
                        Text("प्रदाता अनुरोध: $usage", color = colors.textSecondary, fontSize = 12.sp)
                    }
                    if (status.has("elapsedMs")) {
                        Text("बीता समय: ${status.optLong("elapsedMs") / 1000} सेकंड", color = colors.textTertiary, fontSize = 12.sp)
                    }
                }
                info.outputData.getString(BackgroundTaskQueue.KEY_FINAL_REPORT)?.let { report ->
                    Spacer(Modifier.height(8.dp))
                    Text(if (isEnglishUi) "Verification report" else "सत्यापन रिपोर्ट", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(report, color = colors.textPrimary, fontSize = 12.sp)
                }
                info.outputData.getString(BackgroundTaskQueue.KEY_ERROR)?.let { error ->
                    Text(error, color = Color(0xFFFF9999), fontSize = 12.sp)
                }
            }
        }

        val completedStages = stageEvidence.filter { it.has("output") }
        if (completedStages.isNotEmpty()) {
            Text(if (isEnglishUi) "Evidence from saved stages" else "सेव किए गए चरणों के प्रमाण", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            completedStages.forEach { stage ->
                NovaGlassCard(cornerRadius = 17.dp, elevation = 3.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stage.optString("role"), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text(stage.optString("provider"), color = colors.accent, fontSize = 12.sp)
                    }
                    Text(stage.optString("output"), color = colors.textSecondary, fontSize = 12.sp)
                    Text("प्रयास ${stage.optInt("attempt", 0) + 1}", color = colors.textTertiary, fontSize = 12.sp)
                }
            }
        }

        workId?.let { id ->
            val taskId = "bg_" + id.toString().replace("-", "")
            NovaButton(
                text = if (isEnglishUi) "Remove saved task evidence" else "सेव किए गए कार्य के प्रमाण हटाएँ",
                onClick = {
                    CouncilEvidenceStore(context.applicationContext).removeTask(taskId)
                    EncryptedFeatureStore(context.applicationContext).remove(LAST_COUNCIL_WORK_ID)
                    stageEvidence = emptyList()
                    workInfo = null
                    workId = null
                },
                type = NovaButtonType.TEXT,
                enabled = workInfo?.state?.isFinished == true
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}
