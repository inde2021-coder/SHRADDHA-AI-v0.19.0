package com.Lia.assistant.ui.screens.agents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import `in`.shraddha.ai.future.BackgroundTaskQueue
import `in`.shraddha.ai.future.CouncilExecutionBudget
import `in`.shraddha.ai.future.CouncilEvidenceStore
import `in`.shraddha.ai.future.MainBrainSchedulerRuntime
import `in`.shraddha.ai.future.SharedTaskScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OfflineTaskHandoffScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    var goal by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("GEMINI") }
    var language by remember { mutableStateOf("AUTO") }
    var specialists by remember { mutableIntStateOf(3) }
    var tasks by remember { mutableStateOf(emptyList<SharedTaskScheduler.Snapshot>()) }
    var reports by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Queue long AI tasks to run in the background. Cloud providers require an internet connection." else "लंबे AI कार्यों को बैकग्राउंड में चलाने के लिए कतार में जोड़ें। Cloud providers के लिए इंटरनेट आवश्यक है।") }

    fun refresh() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { MainBrainSchedulerRuntime.get(context.applicationContext).snapshot() }
            }
            result.onSuccess { tasks = it }
                .onFailure { status = it.localizedMessage ?: if (isEnglishUi) "Could not read the task queue." else "टास्क कतार पढ़ी नहीं जा सकी।" }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { navController.popBackStack() }, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Back" else "वापस") }
            Text(if (isEnglishUi) "Background task handoff" else "बैकग्राउंड टास्क हैंडऑफ", style = MaterialTheme.typography.headlineSmall, maxLines = 2)
        }
        Text(if (isEnglishUi) "Persistent background queue" else "स्थायी बैकग्राउंड कतार")
        Text(if (isEnglishUi) "Tasks are stored in an encrypted scheduler and handed to WorkManager. Cloud AI tasks wait for network access; cloud models do not run offline." else "टास्क एन्क्रिप्टेड शेड्यूलर में सुरक्षित होकर WorkManager को सौंपे जाते हैं। Cloud AI टास्क नेटवर्क मिलने तक प्रतीक्षा करते हैं; इससे cloud मॉडल ऑफलाइन नहीं चलते।")
        OutlinedTextField(value = goal, onValueChange = { goal = it.take(2000) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "Enter task / goal…" else "टास्क / लक्ष्य लिखें…") }, minLines = 3, enabled = !busy)
        OutlinedTextField(value = provider, onValueChange = { provider = it.uppercase().filter { c -> c.isLetter() || c == ',' }.take(80) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "AI providers (comma-separated)" else "AI प्रदाता (कॉमा से अलग करें)") }, supportingText = { Text(if (isEnglishUi) "Allowed: GEMINI, OPENAI, GROQ, CLAUDE, PERPLEXITY" else "अनुमत: GEMINI, OPENAI, GROQ, CLAUDE, PERPLEXITY") }, enabled = !busy)
        OutlinedTextField(value = language, onValueChange = { language = it.uppercase().filter { c -> c.isLetter() || c == '-' }.take(20) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (isEnglishUi) "Output language (AUTO, HI, EN)" else "आउटपुट भाषा (AUTO, HI, EN)") }, enabled = !busy)
        Text(if (isEnglishUi) "Specialist agents: $specialists" else "विशेषज्ञ एजेंट: $specialists")
        Slider(value = specialists.toFloat(), onValueChange = { specialists = it.toInt().coerceIn(1, 5) }, valueRange = 1f..5f, steps = 3, enabled = !busy)
        Button(
            onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            BackgroundTaskQueue.enqueue(context.applicationContext, goal.trim(), provider, language, specialists, CouncilExecutionBudget())
                        }
                    }
                    result.onSuccess {
                        goal = ""
                        status = if (isEnglishUi) "Task queued: $it. It will run when network is available and WorkManager schedules it." else "टास्क कतार में जुड़ गया: $it। नेटवर्क उपलब्ध होने और WorkManager शेड्यूल करने पर चलेगा।"
                    }.onFailure { status = it.localizedMessage ?: if (isEnglishUi) "Could not add the task to the queue." else "टास्क कतार में नहीं जुड़ सका।" }
                    busy = false
                    refresh()
                }
            },
            enabled = !busy && goal.isNotBlank() && provider.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) if (busy) { if (isEnglishUi) "Queuing…" else "कतार में जोड़ रहे हैं…" } else if (isEnglishUi) "Add background task" else "बैकग्राउंड टास्क जोड़ें") }
        OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Refresh queue" else "कतार रीफ़्रेश करें") }
        Text(status)
        HorizontalDivider()
        Text(if (isEnglishUi) "Task history (${tasks.size})" else "टास्क इतिहास (${tasks.size})")
        if (tasks.isEmpty()) Text(if (isEnglishUi) "There are no background tasks yet." else "अभी कोई बैकग्राउंड टास्क नहीं है।")
        if (tasks.size > 100) Text(if (isEnglishUi) "Showing the latest 100 tasks." else "नवीनतम 100 टास्क दिखाए जा रहे हैं।")
        tasks.sortedByDescending { it.submittedOrder }.take(100).forEach { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.task.title)
                    Text(item.state.name, color = when (item.state) {
                        SharedTaskScheduler.State.SUCCEEDED -> MaterialTheme.colorScheme.primary
                        SharedTaskScheduler.State.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    })
                    item.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val savedReport = reports[item.task.id].orEmpty()
                    if (savedReport.isNotBlank()) {
                        Text(savedReport, color = MaterialTheme.colorScheme.onSurface)
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                CouncilEvidenceStore(context.applicationContext).readTask(item.task.id)
                            }
                            result.onSuccess { records ->
                                val answer = records.lastOrNull { it.optString("status") == "COMPLETED" }
                                    ?.optString("finalAnswer").orEmpty()
                                reports = reports + (item.task.id to answer)
                                if (answer.isBlank()) status = if (isEnglishUi) "No verified final answer is saved for this task yet." else "इस टास्क के लिए अभी कोई सत्यापित अंतिम जवाब सेव नहीं है।"
                            }.onFailure { status = it.localizedMessage ?: if (isEnglishUi) "Could not read the encrypted task result." else "एन्क्रिप्टेड टास्क परिणाम पढ़ा नहीं जा सका।" }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (savedReport.isBlank()) if (savedReport.isBlank()) { if (isEnglishUi) "View saved result" else "सहेजा परिणाम देखें" } else if (isEnglishUi) "Refresh saved result" else "सहेजा परिणाम रीफ़्रेश करें") }
                    if (item.state == SharedTaskScheduler.State.PENDING || item.state == SharedTaskScheduler.State.RUNNING) {
                        OutlinedButton(onClick = {
                            val id = BackgroundTaskQueue.workIdFromSchedulerTaskId(item.task.id)
                            if (id == null) {
                                status = if (isEnglishUi) "The background-council adapter cannot cancel this task." else "बैकग्राउंड-काउंसिल एडाप्टर इस टास्क को रद्द नहीं कर सकता।"
                            } else {
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { BackgroundTaskQueue.cancel(context.applicationContext, id) }
                                    }
                                    status = result.fold({ if (isEnglishUi) "Cancellation requested for ${item.task.title}." else "${item.task.title} को रद्द करने का अनुरोध भेजा गया।" }, { it.localizedMessage ?: if (isEnglishUi) "Could not cancel the task." else "टास्क रद्द नहीं हो सका।" })
                                    busy = false
                                    refresh()
                                }
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Cancel task" else "रद्द करें") }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
