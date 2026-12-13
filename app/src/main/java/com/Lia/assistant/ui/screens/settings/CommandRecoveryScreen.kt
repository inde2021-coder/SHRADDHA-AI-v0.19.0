package com.Lia.assistant.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaSectionHeader
import com.Lia.assistant.ui.theme.LiaReferenceTheme
import com.Lia.assistant.ui.theme.LocalNovaColors
import `in`.shraddha.ai.operator.CommandExecutionJournal
import `in`.shraddha.ai.operator.CommandStepState
import `in`.shraddha.ai.operator.CommandTaskPlan
import `in`.shraddha.ai.operator.CommandTaskStep
import `in`.shraddha.ai.operator.VoiceToolActionJournal
import `in`.shraddha.ai.future.MainBrain

private data class RecoverySelection(
    val planId: String,
    val step: CommandTaskStep,
    val completed: Boolean
)

private data class InterruptedWorkflowSelection(
    val review: MainBrain.InterruptedWorkflowReview,
    val completed: Boolean
)

@Composable
fun CommandRecoveryScreen(navController: NavController) {
    LiaReferenceTheme {
        val context = LocalContext.current
        val colors = LocalNovaColors.current
        val journal = remember(context) { CommandExecutionJournal(context.applicationContext) }
        val mainBrain = remember(context) {
            MainBrain(context = context.applicationContext, executeVerified = { _, _ -> false })
        }
        var plans by remember { mutableStateOf<List<CommandTaskPlan>>(emptyList()) }
        var interruptedReviews by remember { mutableStateOf<List<MainBrain.InterruptedWorkflowReview>>(emptyList()) }
        var error by remember { mutableStateOf<String?>(null) }
        var selection by remember { mutableStateOf<RecoverySelection?>(null) }
        var interruptedSelection by remember { mutableStateOf<InterruptedWorkflowSelection?>(null) }
        var refreshToken by remember { mutableStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current

        fun refresh() {
            runCatching {
                check(journal.recoverInterruptedSteps()) { "Interrupted task recovery could not be saved. New actions must remain blocked." }
                val voicePlans = journal.recoverablePlans().filter { plan ->
                    plan.steps.any { step -> step.capability == "voice_tool" }
                }
                val workflowReviews = mainBrain.reviewInterruptedWorkflows()
                voicePlans to workflowReviews
            }.onSuccess {
                plans = it.first
                interruptedReviews = it.second
                error = null
            }.onFailure {
                error = it.localizedMessage ?: "Task recovery data could not be read safely."
            }
        }

        LaunchedEffect(refreshToken) { refresh() }
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) refreshToken++
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
                }
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text("Universal Task Recovery", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Pending and uncertain actions", color = colors.textSecondary, fontSize = 12.sp)
                }
            }

            NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "यह स्क्रीन किसी action को दोबारा नहीं चलाती। पहले संबंधित app खोलकर खुद जाँचें। केवल तभी result दर्ज करें जब आपने target app में वास्तविक स्थिति देख ली हो।",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }

            error?.let {
                NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(it, color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                }
            }

            if (plans.isEmpty() && interruptedReviews.isEmpty() && error == null) {
                NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("कोई pending या unresolved task नहीं है।", color = colors.textPrimary, modifier = Modifier.padding(12.dp))
                }
            }

            if (interruptedReviews.isNotEmpty()) {
                NovaSectionHeader(title = "Interrupted Android / Windows workflows")
                interruptedReviews.forEach { review ->
                    NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(review.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text("${review.action} • ${review.packageName}", color = colors.textSecondary, fontSize = 12.sp)
                            Text("Recovery: ${review.recovery.name}", color = colors.textSecondary, fontSize = 12.sp)
                            if (review.recovery in setOf(
                                    `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.VERIFIED_COMPLETE,
                                    `in`.shraddha.ai.operator.OperatorActionJournal.Recovery.MANUALLY_VERIFIED
                                )) {
                                NovaButton(
                                    text = "Verified step के बाद जारी रखें",
                                    onClick = {
                                        if (mainBrain.resumeInterruptedWorkflow(review.workflowId) != null) refreshToken++
                                        else error = "Workflow resume नहीं हुआ; कोई नया step dispatch नहीं किया गया।"
                                    }
                                )
                            } else {
                                Text(
                                    "Target app या paired PC पर वास्तविक स्थिति जाँचें। यहाँ से कोई action अपने-आप replay नहीं होगा।",
                                    color = colors.error,
                                    fontSize = 12.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    NovaButton(
                                        text = "पूरा हुआ",
                                        onClick = { interruptedSelection = InterruptedWorkflowSelection(review, true) }
                                    )
                                    NovaButton(
                                        text = "नहीं हुआ",
                                        type = NovaButtonType.TEXT,
                                        onClick = { interruptedSelection = InterruptedWorkflowSelection(review, false) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            plans.forEach { plan ->
                NovaSectionHeader(title = "Task • ${plan.createdAt}")
                NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        plan.steps.forEach { step ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(step.action, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${step.capability} • ${step.state.name}", color = colors.textSecondary, fontSize = 12.sp)
                                if (step.state == CommandStepState.UNCERTAIN) {
                                    Text(
                                        "बाहरी action हुआ या नहीं, यह निश्चित नहीं है। इसे अपने आप retry नहीं किया जाएगा।",
                                        color = colors.error,
                                        fontSize = 12.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        NovaButton(
                                            text = "App में पूरा हुआ",
                                            onClick = { selection = RecoverySelection(plan.id, step, true) }
                                        )
                                        NovaButton(
                                            text = "नहीं हुआ",
                                            type = NovaButtonType.TEXT,
                                            onClick = { selection = RecoverySelection(plan.id, step, false) }
                                        )
                                    }
                                }
                            }
                        }
                        if (plan.steps.any { it.state == CommandStepState.PENDING }) {
                            NovaButton(
                                text = "बाकी steps रद्द करें",
                                type = NovaButtonType.TEXT,
                                onClick = {
                                    if (journal.cancelPending(plan.id)) refreshToken++ else error = "Pending steps cancel नहीं हो सके।"
                                }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        interruptedSelection?.let { chosen ->
            AlertDialog(
                onDismissRequest = { interruptedSelection = null },
                title = { Text(if (chosen.completed) "Interrupted workflow पूरा हुआ?" else "Interrupted workflow execute नहीं हुआ?") },
                text = {
                    Text(
                        if (chosen.completed)
                            "क्या आपने संबंधित Android app या paired Windows PC में जाकर इस step का वास्तविक परिणाम जाँच लिया है? पुष्टि के बाद केवल बचे हुए steps resume होंगे।"
                        else
                            "क्या आपने संबंधित app/PC में जाँचकर पुष्टि की है कि यह step हुआ ही नहीं? पुष्टि के बाद केवल उसी step से retry queue बनेगी।"
                    )
                },
                confirmButton = {
                    NovaButton(text = "हाँ, पुष्टि की", onClick = {
                        val review = chosen.review
                        val result = if (chosen.completed) {
                            mainBrain.resumeInterruptedWorkflow(review.workflowId, manuallyVerified = true)
                        } else {
                            mainBrain.retryInterruptedWorkflow(review.workflowId, manuallyConfirmedNotExecuted = true)
                        }
                        interruptedSelection = null
                        if (result == null) error = "Recovery save/queue नहीं हुई। पुराना workflow सुरक्षित रूप से unresolved रहेगा."
                        else refreshToken++
                    })
                },
                dismissButton = {
                    NovaButton(text = "रद्द करें", type = NovaButtonType.TEXT, onClick = { interruptedSelection = null })
                }
            )
        }

        selection?.let { chosen ->
            AlertDialog(
                onDismissRequest = { selection = null },
                title = { Text(if (chosen.completed) "Task पूरा verify करें" else "Task execute नहीं हुआ?") },
                text = {
                    Text(
                        if (chosen.completed)
                            "क्या आपने target app में जाकर action का वास्तविक परिणाम देख लिया है? इससे केवल journal update होगा, कोई action नहीं चलेगा।"
                        else
                            "क्या आपने target app में जाँचकर पुष्टि की है कि action हुआ ही नहीं? इसे blocked दर्ज किया जाएगा; दोबारा execution अपने आप नहीं होगा।"
                    )
                },
                confirmButton = {
                    NovaButton(text = "हाँ, पुष्टि की", onClick = {
                        val state = if (chosen.completed) CommandStepState.SUCCEEDED else CommandStepState.BLOCKED
                        val evidence = if (chosen.completed) "user_checked_target_app" else "user_confirmed_not_executed"
                        val saved = if (chosen.step.capability == "voice_tool") {
                            val voiceJournal = VoiceToolActionJournal(context.applicationContext)
                            val voiceEntry = voiceJournal.latestResult().getOrNull()
                            when {
                                voiceEntry == null -> null
                                chosen.completed -> voiceJournal.markManuallyVerified(voiceEntry.taskId).let { if (it) chosen.step else null }
                                else -> voiceJournal.markManuallyNotExecuted(voiceEntry.taskId).let { if (it) chosen.step else null }
                            }
                        } else {
                            journal.reconcile(chosen.planId, chosen.step.id, state, evidence)
                        }
                        selection = null
                        if (saved == null) error = "Recovery update save नहीं हुआ। Task unresolved ही रहेगा।" else refreshToken++
                    })
                },
                dismissButton = {
                    NovaButton(text = "रद्द करें", type = NovaButtonType.TEXT, onClick = { selection = null })
                }
            )
        }
    }
}
