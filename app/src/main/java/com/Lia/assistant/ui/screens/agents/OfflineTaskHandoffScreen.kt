package com.Lia.assistant.ui.screens.agents

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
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
    var status by remember { mutableStateOf("Queue long-running AI work for background execution. Internet is required for cloud providers.") }

    fun refresh() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { MainBrainSchedulerRuntime.get(context.applicationContext).snapshot() }
            }
            result.onSuccess { tasks = it }
                .onFailure { status = it.localizedMessage ?: "Could not read task queue." }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }) { Text("Back") }
            Text(
                "Offline Task Handoff",
                modifier = Modifier.weight(1f).padding(top = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("Persistent background queue")
        Text("Tasks are saved in the encrypted scheduler snapshot and handed to WorkManager. Cloud AI tasks wait for a network connection; this does not make cloud models work offline.")
        OutlinedTextField(value = goal, onValueChange = { goal = it.take(2000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Task / goal") }, minLines = 3, enabled = !busy)
        OutlinedTextField(value = provider, onValueChange = { provider = it.uppercase(java.util.Locale.ROOT).filter { c -> c.isLetter() || c == ',' }.take(80) }, modifier = Modifier.fillMaxWidth(), label = { Text("AI providers (comma-separated)") }, supportingText = { Text("Allowed: GEMINI, OPENAI, GROQ, CLAUDE, PERPLEXITY") }, enabled = !busy)
        OutlinedTextField(value = language, onValueChange = { language = it.uppercase(java.util.Locale.ROOT).filter { c -> c.isLetter() || c == '-' }.take(20) }, modifier = Modifier.fillMaxWidth(), label = { Text("Output language (AUTO, HI, EN, MR, SA)") }, enabled = !busy)
        Text("Specialist agents: $specialists")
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
                        status = "Task queued: $it. It will run when the device has network access and WorkManager schedules it."
                    }.onFailure { status = it.localizedMessage ?: "Task could not be queued." }
                    busy = false
                    refresh()
                }
            },
            enabled = !busy && goal.isNotBlank() && provider.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Queuing…" else "Queue background task") }
        OutlinedButton(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Refresh queue") }
        Text(status)
        HorizontalDivider()
        Text("TASK HISTORY (${tasks.size})")
        if (tasks.isEmpty()) Text("No background tasks yet.")
        if (tasks.size > 100) Text("Showing the latest 100 tasks.")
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
                                if (answer.isBlank()) status = "No verified final answer is saved for this task yet."
                            }.onFailure { status = it.localizedMessage ?: "Could not read encrypted task result." }
                        }
                    }) { Text(if (savedReport.isBlank()) "View saved result" else "Refresh saved result") }
                    if (item.state == SharedTaskScheduler.State.PENDING || item.state == SharedTaskScheduler.State.RUNNING) {
                        OutlinedButton(onClick = {
                            val id = BackgroundTaskQueue.workIdFromSchedulerTaskId(item.task.id)
                            if (id == null) {
                                status = "This task cannot be cancelled by the background-council adapter."
                            } else {
                                busy = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { BackgroundTaskQueue.cancel(context.applicationContext, id) }
                                    }
                                    status = result.fold({ "Cancellation requested for ${item.task.title}." }, { it.localizedMessage ?: "Cancellation failed." })
                                    busy = false
                                    refresh()
                                }
                            }
                        }, enabled = !busy) { Text("Cancel") }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
