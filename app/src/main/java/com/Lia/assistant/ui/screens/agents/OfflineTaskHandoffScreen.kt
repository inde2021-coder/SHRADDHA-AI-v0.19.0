package com.Lia.assistant.ui.screens.agents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.imePadding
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
    val scope = rememberCoroutineScope()
    var goal by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("GEMINI") }
    var language by remember { mutableStateOf("AUTO") }
    var specialists by remember { mutableIntStateOf(3) }
    var tasks by remember { mutableStateOf(emptyList<SharedTaskScheduler.Snapshot>()) }
    var reports by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("लंबे AI कार्यों को बैकग्राउंड में चलाने के लिए कतार में जोड़ें। Cloud providers के लिए इंटरनेट आवश्यक है।") }

    fun refresh() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { MainBrainSchedulerRuntime.get(context.applicationContext).snapshot() }
            }
            result.onSuccess { tasks = it }
                .onFailure { status = it.localizedMessage ?: "टास्क कतार पढ़ी नहीं जा सकी।" }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { navController.popBackStack() }, modifier = Modifier.fillMaxWidth()) { Text("वापस") }
            Text("ऑफलाइन टास्क हैंडऑफ", style = MaterialTheme.typography.headlineSmall, maxLines = 2)
        }
        Text("स्थायी बैकग्राउंड कतार")
        Text("टास्क एन्क्रिप्टेड शेड्यूलर में सुरक्षित होकर WorkManager को सौंपे जाते हैं। Cloud AI टास्क नेटवर्क मिलने तक प्रतीक्षा करते हैं; इससे cloud मॉडल ऑफलाइन नहीं चलते।")
        OutlinedTextField(value = goal, onValueChange = { goal = it.take(2000) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("टास्क / लक्ष्य लिखें…") }, minLines = 3, enabled = !busy)
        OutlinedTextField(value = provider, onValueChange = { provider = it.uppercase().filter { c -> c.isLetter() || c == ',' }.take(80) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("AI प्रदाता (कॉमा से अलग करें)") }, supportingText = { Text("अनुमत: GEMINI, OPENAI, GROQ, CLAUDE, PERPLEXITY") }, enabled = !busy)
        OutlinedTextField(value = language, onValueChange = { language = it.uppercase().filter { c -> c.isLetter() || c == '-' }.take(20) }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("आउटपुट भाषा (AUTO, HI, EN, MR, SA)") }, enabled = !busy)
        Text("विशेषज्ञ एजेंट: $specialists")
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
                        status = "टास्क कतार में जुड़ गया: $it। नेटवर्क उपलब्ध होने और WorkManager शेड्यूल करने पर चलेगा।"
                    }.onFailure { status = it.localizedMessage ?: "टास्क कतार में नहीं जुड़ सका।" }
                    busy = false
                    refresh()
                }
            },
            enabled = !busy && goal.isNotBlank() && provider.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "कतार में जोड़ रहे हैं…" else "बैकग्राउंड टास्क जोड़ें") }
        OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("कतार रीफ़्रेश करें") }
        Text(status)
        HorizontalDivider()
        Text("टास्क इतिहास (${tasks.size})")
        if (tasks.isEmpty()) Text("अभी कोई बैकग्राउंड टास्क नहीं है।")
        if (tasks.size > 100) Text("नवीनतम 100 टास्क दिखाए जा रहे हैं।")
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
                                if (answer.isBlank()) status = "इस टास्क के लिए अभी कोई सत्यापित अंतिम जवाब सेव नहीं है।"
                            }.onFailure { status = it.localizedMessage ?: "एन्क्रिप्टेड टास्क परिणाम पढ़ा नहीं जा सका।" }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (savedReport.isBlank()) "सहेजा परिणाम देखें" else "सहेजा परिणाम रीफ़्रेश करें") }
                    if (item.state == SharedTaskScheduler.State.PENDING || item.state == SharedTaskScheduler.State.RUNNING) {
                        OutlinedButton(onClick = {
                            val id = BackgroundTaskQueue.workIdFromSchedulerTaskId(item.task.id)
                            if (id == null) {
                                status = "बैकग्राउंड-काउंसिल एडाप्टर इस टास्क को रद्द नहीं कर सकता।"
                            } else {
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { BackgroundTaskQueue.cancel(context.applicationContext, id) }
                                    }
                                    status = result.fold({ "${item.task.title} को रद्द करने का अनुरोध भेजा गया।" }, { it.localizedMessage ?: "टास्क रद्द नहीं हो सका।" })
                                    busy = false
                                    refresh()
                                }
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("रद्द करें") }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
