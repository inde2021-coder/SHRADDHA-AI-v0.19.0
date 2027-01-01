package com.Lia.assistant.ui.screens.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.compose.ui.platform.LocalContext
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.future.MilestoneState
import `in`.shraddha.ai.future.ProjectPlan
import `in`.shraddha.ai.future.ProjectPlanStore
import `in`.shraddha.ai.future.ProjectWorkspace
import `in`.shraddha.ai.future.ProjectWorkflowStore
import `in`.shraddha.ai.future.ProjectWorkflowSnapshot
import `in`.shraddha.ai.future.ProjectWorkflowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun ProjectLabScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var milestoneText by remember { mutableStateOf("") }
    var sequentialDependencies by remember { mutableStateOf(true) }
    var plans by remember { mutableStateOf(emptyList<ProjectPlan>()) }
    var status by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ProjectPlan?>(null) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var workflowSnapshots by remember { mutableStateOf<Map<String, ProjectWorkflowSnapshot>>(emptyMap()) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri != null && json != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                            ?: error(if (isEnglishUi) "Could not open the selected backup destination." else "चुने गए बैकअप का सेव स्थान नहीं खुल सका।")
                    }
                }
                status = result.fold({ if (isEnglishUi) "Project backup exported successfully." else "प्रोजेक्ट बैकअप सफलतापूर्वक एक्सपोर्ट हुआ।" }, { if (isEnglishUi) "Backup export failed: ${it.message}" else "बैकअप एक्सपोर्ट विफल: ${it.message}" })
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isSaving = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error(if (isEnglishUi) "Could not open the selected backup." else "चुना गया बैकअप नहीं खुल सका।")
                        val raw = input.use { readBoundedText(it, 1_000_000, if (isEnglishUi) "Backup file exceeds the 1 MB limit." else "बैकअप फ़ाइल 1 MB की सीमा से बड़ी है।") }
                        ProjectPlanStore(context).importJson(raw).getOrThrow()
                    }
                }
                result.onSuccess {
                    plans = it
                    status = if (isEnglishUi) "Backup restored. Existing projects were preserved." else "बैकअप बहाल हो गया। मौजूदा प्रोजेक्ट सुरक्षित रखे गए हैं।"
                }.onFailure {
                    status = if (isEnglishUi) "Backup import failed: ${it.message ?: "Invalid backup"}" else "बैकअप इम्पोर्ट विफल: ${it.message ?: "अमान्य बैकअप"}"
                }
                isSaving = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            ProjectPlanStore(context).loadAll()
        }
        result.onSuccess {
            plans = it
            status = ""
        }.onFailure {
            // An unreadable encrypted vault is not an empty project list.
            status = if (isEnglishUi) "Could not open encrypted project storage: ${it.message ?: "Storage unavailable"}. Existing plans were not changed." else "प्रोजेक्ट की एन्क्रिप्टेड स्टोरेज नहीं खुली: ${it.message ?: "स्टोरेज उपलब्ध नहीं"}। मौजूदा प्लान में बदलाव नहीं हुआ।"
        }
    }

    LaunchedEffect(plans) {
        if (plans.isNotEmpty()) {
            val store = ProjectWorkflowStore(context)
            val restored = withContext(Dispatchers.IO) {
                plans.mapNotNull { plan ->
                    store.load(plan.id).getOrNull()?.let { plan.id to it }
                }.toMap()
            }
            workflowSnapshots = restored
        }
    }

    fun updateWorkflow(plan: ProjectPlan, operation: suspend () -> Result<ProjectWorkflowSnapshot>) {
        scope.launch {
            isSaving = true
            val result = withContext(Dispatchers.IO) { operation() }
            result.onSuccess { snapshot ->
                workflowSnapshots = workflowSnapshots + (plan.id to snapshot)
                status = snapshot.message
            }.onFailure { status = it.message ?: if (isEnglishUi) "Workflow could not be completed." else "कार्यप्रवाह पूरा नहीं हो सका।" }
            isSaving = false
        }
    }

    fun persist(plan: ProjectPlan) {
        scope.launch {
            isSaving = true
            val result = withContext(Dispatchers.IO) { ProjectPlanStore(context).save(plan) }
            result.onSuccess {
                plans = it
                status = if (isEnglishUi) "Project plan saved securely." else "प्रोजेक्ट प्लान सुरक्षित रूप से सेव हो गया।"
            }.onFailure {
                status = it.message ?: if (isEnglishUi) "Could not save the project plan." else "प्रोजेक्ट प्लान सेव नहीं हो सका।"
            }
            isSaving = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = if (isEnglishUi) "Project Lab" else "प्रोजेक्ट लैब",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
            }
        )

        NovaButton(
            text = if (isEnglishUi) "OPEN VISUAL APP BUILDER" else "विज़ुअल ऐप बिल्डर खोलें",
            onClick = { navController.navigate("app_builder") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isSaving
        )
        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AccountTree, contentDescription = null, tint = colors.accent)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(if (isEnglishUi) "Local-first project planner" else "लोकल-फर्स्ट प्रोजेक्ट प्लानर", color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(if (isEnglishUi) "Milestones • dependencies • progress • encrypted storage" else "माइलस्टोन • निर्भरताएँ • प्रगति • एन्क्रिप्टेड स्टोरेज", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            Text(if (isEnglishUi) "Project name" else "प्रोजेक्ट का नाम", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            NovaTextField(
                value = title,
                onValueChange = { title = it.take(160) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = if (isEnglishUi) "Example: Build my business website" else "उदाहरण: मेरी बिज़नेस वेबसाइट बनाएँ",
                singleLine = true
            )
            Text(if (isEnglishUi) "Milestones (one per line, up to 30)" else "माइलस्टोन (हर लाइन में एक, अधिकतम 30)", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            NovaTextField(
                value = milestoneText,
                onValueChange = { milestoneText = it.take(5_000) },
                modifier = Modifier.fillMaxWidth().height(140.dp),
                placeholder = if (isEnglishUi) "Research requirements\nCreate the design\nPrepare the first version\nReview and publish" else "ज़रूरतों पर शोध करें\nडिज़ाइन बनाएँ\nपहला संस्करण तैयार करें\nसमीक्षा करके प्रकाशित करें",
                singleLine = false
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = sequentialDependencies,
                    onCheckedChange = { sequentialDependencies = it },
                    enabled = !isSaving
                )
                Column(Modifier.weight(1f)) {
                    Text(if (isEnglishUi) "Require milestones to be completed in order" else "माइलस्टोन क्रम से पूरे करना अनिवार्य करें", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (isEnglishUi) "The next step unlocks only after the previous step is DONE." else "पिछला चरण DONE होने पर ही अगला चरण खुलेगा।", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            NovaButton(
                text = if (isSaving) { if (isEnglishUi) "Saving…" else "सेव हो रहा है…" } else if (isEnglishUi) "Create project plan" else "प्रोजेक्ट प्लान बनाएँ",
                onClick = {
                    val milestones = milestoneText.lines().map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    if (title.isBlank()) status = if (isEnglishUi) "Enter a project name." else "प्रोजेक्ट का नाम दर्ज करना ज़रूरी है।"
                    else if (milestones.isEmpty() || milestones.size > 30) status = if (isEnglishUi) "Enter between 1 and 30 unique milestones." else "1 से 30 अलग-अलग माइलस्टोन दर्ज करें।"
                    else {
                        val created = runCatching { ProjectWorkspace.create(title, milestones, sequentialDependencies) }
                        created.onSuccess {
                            persist(it)
                            title = ""
                            milestoneText = ""
                        }.onFailure { status = it.message ?: if (isEnglishUi) "Could not create the project plan." else "प्रोजेक्ट प्लान नहीं बनाया जा सका।" }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isSaving
            )
        }

        NovaGlassCard(cornerRadius = 18.dp, elevation = 3.dp) {
            Text(if (isEnglishUi) "Project backup" else "प्रोजेक्ट बैकअप", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(if (isEnglishUi) "Export or restore a JSON backup. Duplicate IDs are rejected and existing plans are not overwritten." else "JSON बैकअप एक्सपोर्ट या बहाल करें। डुप्लिकेट ID अस्वीकार होंगी और मौजूदा प्लान ओवरराइट नहीं होंगे।", color = colors.textSecondary, fontSize = 12.sp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(
                    text = if (isEnglishUi) "Export backup" else "बैकअप एक्सपोर्ट करें",
                    onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { ProjectPlanStore(context).exportJson() }
                            result.onSuccess {
                                pendingExportJson = it
                                exportLauncher.launch("shraddha-projects-backup.json")
                            }.onFailure { status = if (isEnglishUi) "Backup export failed: ${it.message}" else "बैकअप एक्सपोर्ट विफल: ${it.message}" }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSaving && plans.isNotEmpty()
                )
                NovaButton(
                    text = if (isEnglishUi) "Restore backup" else "बैकअप बहाल करें",
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/json", "text/plain")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSaving
                )
            }
        }

        if (status.isNotBlank()) {
            NovaGlassCard {
                Text(status, color = colors.textSecondary, fontSize = 12.sp)
            }
        }

        if (plans.isEmpty()) {
            NovaGlassCard {
                Text(if (isEnglishUi) "There are no project plans yet. Create one above; plans are encrypted on this device." else "अभी कोई प्रोजेक्ट प्लान नहीं है। ऊपर नया प्लान बनाएँ; प्लान इसी डिवाइस पर एन्क्रिप्टेड रहेंगे।", color = colors.textSecondary, fontSize = 12.sp)
            }
        } else {
            plans.forEach { plan ->
                NovaGlassCard(cornerRadius = 20.dp, elevation = 4.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(plan.title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(if (isEnglishUi) "${ProjectWorkspace.progress(plan)}% complete • ${plan.milestones.size} milestones" else "${ProjectWorkspace.progress(plan)}% पूरा • ${plan.milestones.size} माइलस्टोन", color = colors.textSecondary, fontSize = 12.sp)
                        }
                        TextButton(onClick = { pendingDelete = plan }) {
                            Text(if (isEnglishUi) "Delete" else "हटाएँ", color = Color(0xFFFF9A9A))
                        }
                    }
                    val workflow = workflowSnapshots[plan.id]
                    val workflowStore = remember(plan.id) { ProjectWorkflowStore(context) }
                    Text(
                        if (isEnglishUi) "Workflow: ${workflow?.state?.name ?: "NOT STARTED"} • ${workflow?.completedMilestoneIds?.size ?: 0}/${plan.milestones.size} checkpoints" else "कार्यप्रवाह: ${workflow?.state?.name ?: "शुरू नहीं"} • ${workflow?.completedMilestoneIds?.size ?: 0}/${plan.milestones.size} चेकपॉइंट",
                        color = colors.textSecondary, fontSize = 12.sp
                    )
                    if (workflow?.message?.isNotBlank() == true) {
                        Text(workflow.message, color = colors.textTertiary, fontSize = 12.sp)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NovaButton(
                            text = if (workflow == null || workflow.state == ProjectWorkflowState.IDLE) { if (isEnglishUi) "Start workflow" else "कार्यप्रवाह शुरू करें" } else { if (isEnglishUi) "Resume workflow" else "कार्यप्रवाह फिर शुरू करें" },
                            onClick = {
                                if (workflow == null || workflow.state == ProjectWorkflowState.IDLE || workflow.state == ProjectWorkflowState.COMPLETED) {
                                    updateWorkflow(plan) { workflowStore.start(plan) }
                                } else updateWorkflow(plan) { workflowStore.resume(plan.id) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isSaving && workflow?.state != ProjectWorkflowState.RUNNING
                        )
                        NovaButton(
                            text = if (isEnglishUi) "Pause" else "रोकें",
                            onClick = { updateWorkflow(plan) { workflowStore.pause(plan.id) } },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isSaving && workflow?.state == ProjectWorkflowState.RUNNING,
                            type = com.Lia.assistant.ui.components.NovaButtonType.SECONDARY
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NovaButton(
                            text = if (isEnglishUi) "Rollback checkpoint" else "पिछला चेकपॉइंट वापस करें",
                            onClick = {
                                scope.launch {
                                    isSaving = true
                                    val result = withContext(Dispatchers.IO) { workflowStore.rollbackLastCheckpoint(plan) }
                                    result.onSuccess { (revisedPlan, snapshot) ->
                                        val saved = withContext(Dispatchers.IO) { ProjectPlanStore(context).save(revisedPlan) }
                                        saved.onSuccess {
                                            plans = it
                                            workflowSnapshots = workflowSnapshots + (plan.id to snapshot)
                                            status = snapshot.message
                                        }.onFailure { status = it.message ?: if (isEnglishUi) "Rollback plan save failed." else "वापसी के बाद प्लान सेव नहीं हो सका।" }
                                    }.onFailure { status = it.message ?: if (isEnglishUi) "Rollback failed." else "पिछला चेकपॉइंट वापस नहीं हो सका।" }
                                    isSaving = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isSaving && workflow != null && workflow.state != ProjectWorkflowState.RUNNING && workflow.completedMilestoneIds.isNotEmpty(),
                            type = com.Lia.assistant.ui.components.NovaButtonType.SECONDARY
                        )
                    }
                    Text(
                        if (isEnglishUi) "Workflow records checkpoints and recovers interrupted sessions as PAUSED. It does not silently replay external actions; milestone completion still needs explicit confirmation." else "कार्यप्रवाह चेकपॉइंट सुरक्षित रखता है और बाधित सत्र को PAUSED स्थिति में लौटाता है। यह बाहरी कार्रवाइयों को चुपचाप दोबारा नहीं चलाता; हर माइलस्टोन पूरा होने की स्पष्ट पुष्टि आवश्यक है।",
                        color = colors.textTertiary, fontSize = 12.sp
                    )

                                        plan.milestones.forEach { milestone ->
                        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                            Text(milestone.title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (milestone.note.isNotBlank()) {
                                Text(milestone.note, color = colors.textTertiary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (workflow?.state == ProjectWorkflowState.RUNNING && workflow.currentMilestoneId == milestone.id) {
                                NovaButton(
                                    text = if (isEnglishUi) "Confirm checkpoint • ${milestone.title.take(24)}" else "चेकपॉइंट की पुष्टि • ${milestone.title.take(24)}",
                                    onClick = {
                                        scope.launch {
                                            isSaving = true
                                            val result = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val updatedPlan = ProjectWorkspace.update(plan, milestone.id, MilestoneState.DONE, if (isEnglishUi) "Checkpoint confirmed by user at ${System.currentTimeMillis()}." else "उपयोगकर्ता ने चेकपॉइंट की पुष्टि की: ${System.currentTimeMillis()}.")
                                                    val snapshot = workflowStore.checkpoint(plan, milestone.id, if (isEnglishUi) "User confirmed milestone completion: ${milestone.title}" else "उपयोगकर्ता ने माइलस्टोन पूरा होने की पुष्टि की: ${milestone.title}").getOrThrow()
                                                    ProjectPlanStore(context).save(updatedPlan).getOrThrow()
                                                    updatedPlan to snapshot
                                                }
                                            }
                                            result.onSuccess { (updatedPlan, snapshot) ->
                                                plans = ProjectPlanStore(context).loadAll().getOrElse { plans }
                                                workflowSnapshots = workflowSnapshots + (plan.id to snapshot)
                                                status = snapshot.message
                                            }.onFailure { status = it.message ?: if (isEnglishUi) "Checkpoint could not be saved." else "चेकपॉइंट सेव नहीं हो सका।" }
                                            isSaving = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !isSaving
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(
                                    MilestoneState.TODO to "TODO",
                                    MilestoneState.IN_PROGRESS to "DOING",
                                    MilestoneState.BLOCKED to "BLOCKED",
                                    MilestoneState.DONE to "DONE"
                                ).forEach { (state, label) ->
                                    FilterChip(
                                        selected = milestone.state == state,
                                        onClick = {
                                            val updated = runCatching {
                                                ProjectWorkspace.update(plan, milestone.id, state, milestone.note)
                                            }
                                            updated.onSuccess { persist(it) }
                                                .onFailure { status = it.message ?: if (isEnglishUi) "Milestone update failed." else "माइलस्टोन अपडेट विफल हुआ।" }
                                        },
                                        label = { Text(label, fontSize = 12.sp) },
                                        enabled = !isSaving
                                    )
                                }
                            }
                        }
                    }
                    Text(if (isEnglishUi) "Marking a milestone complete means you reported it as complete; Shraddha has not independently verified it." else "पूरा चिह्नित करने का अर्थ है कि आपने माइलस्टोन पूरा बताया है; श्रद्धा ने इसकी स्वतंत्र पुष्टि नहीं की है।", color = colors.textTertiary, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    pendingDelete?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (isEnglishUi) "Delete project plan?" else "प्रोजेक्ट प्लान हटाएँ?") },
            text = { Text(if (isEnglishUi) "This will permanently delete ‘${plan.title}’ and its saved milestones from this device." else "इससे ‘${plan.title}’ और उसके सेव किए गए माइलस्टोन इस डिवाइस से स्थायी रूप से हट जाएँगे।") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { ProjectPlanStore(context).delete(plan.id) }
                        result.onSuccess { plans = it; status = if (isEnglishUi) "Project deleted." else "प्रोजेक्ट हटा दिया गया।" }
                            .onFailure { status = it.message ?: if (isEnglishUi) "Could not delete the project." else "प्रोजेक्ट हटाया नहीं जा सका।" }
                        pendingDelete = null
                    }
                }) { Text(if (isEnglishUi) "Delete" else "हटाएँ") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") }
            }
        )
    }
}

/** Reads an untrusted backup with a strict byte cap before parsing it. */
private fun readBoundedText(input: java.io.InputStream, maxBytes: Int, tooLargeMessage: String): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= maxBytes) { tooLargeMessage }
        output.write(buffer, 0, count)
    }
    return output.toString(Charsets.UTF_8.name())
}
