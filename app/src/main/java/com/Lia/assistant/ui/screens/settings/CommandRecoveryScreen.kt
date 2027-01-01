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
import android.content.Intent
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
import androidx.compose.foundation.layout.navigationBarsPadding
 
private data class RecoverySelection(
    val planId: String,
    val step: CommandTaskStep,
    val completed: Boolean
)


@Composable
fun CommandRecoveryScreen(navController: NavController) {
    LiaReferenceTheme {
        val context = LocalContext.current
        val colors = LocalNovaColors.current
        val isEnglishUi = context.resources.configuration.locales[0].language == "en"
        val journal = remember(context) { CommandExecutionJournal(context.applicationContext) }
         var plans by remember { mutableStateOf<List<CommandTaskPlan>>(emptyList()) }
         var error by remember { mutableStateOf<String?>(null) }
        var selection by remember { mutableStateOf<RecoverySelection?>(null) }
         var refreshToken by remember { mutableStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current

        fun refresh() {
            runCatching {
                // Process-start recovery belongs to LiaApplication; opening this screen must
                // never turn a still-running action into UNCERTAIN while it may be executing.
                val voicePlans = journal.recoverablePlans().filter { plan ->
                    plan.steps.any { step -> step.capability == "voice_tool" }
                }
                voicePlans
            }.onSuccess {
                plans = it
                error = null
            }.onFailure {
                error = it.localizedMessage ?: if (isEnglishUi) "Task recovery data could not be read safely." else "टास्क रिकवरी डेटा सुरक्षित रूप से पढ़ा नहीं जा सका।"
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
            modifier = Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(if (isEnglishUi) "Universal Task Recovery" else "यूनिवर्सल टास्क रिकवरी", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(if (isEnglishUi) "Pending and uncertain actions" else "लंबित और अनिश्चित कार्रवाइयाँ", color = colors.textSecondary, fontSize = 12.sp)
                }
            }

            NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (isEnglishUi) "This screen never runs an action again. Open the relevant app and check it yourself first. Record a result only after you have verified the actual state in the target app." else "यह स्क्रीन किसी action को दोबारा नहीं चलाती। पहले संबंधित app खोलकर खुद जाँचें। केवल तभी result दर्ज करें जब आपने target app में वास्तविक स्थिति देख ली हो।",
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

            if (plans.isEmpty() && error == null) {
                NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(if (isEnglishUi) "There are no unresolved voice-tool tasks. Review Android/Windows workflows in Operator Recovery above." else "कोई unresolved voice-tool task नहीं है। Android/Windows workflows ऊपर दिए Operator Recovery में देखें।", color = colors.textPrimary, modifier = Modifier.padding(12.dp))
                }
            }

            NovaSectionHeader(title = if (isEnglishUi) "Android / Windows workflow recovery" else "Android / Windows वर्कफ़्लो रिकवरी")
            NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (isEnglishUi) "Review interrupted workflows from a paired device or Android Operator and use the safe resume/retry controls in the Operator panel." else "Paired device या Android Operator के interrupted workflows की समीक्षा और सुरक्षित resume/retry नियंत्रण Operator panel में उपलब्ध हैं।",
                        color = colors.textPrimary,
                        fontSize = 13.sp
                    )
                    NovaButton(
                        text = if (isEnglishUi) "Open Operator Recovery" else "Operator Recovery खोलें",
                        onClick = {
                            context.startActivity(Intent(context, `in`.shraddha.ai.operator.OperatorActivity::class.java))
                        }
                    )
                }
            }

            plans.forEach { plan ->
                NovaSectionHeader(title = if (isEnglishUi) "Task • ${plan.createdAt}" else "टास्क • ${plan.createdAt}")
                NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        plan.steps.forEach { step ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(step.action, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${step.capability} • ${step.state.name}", color = colors.textSecondary, fontSize = 12.sp)
                                if (step.state == CommandStepState.UNCERTAIN) {
                                    Text(
                                        if (isEnglishUi) "It is uncertain whether the external action ran. It will not be retried automatically." else "बाहरी action हुआ या नहीं, यह निश्चित नहीं है। इसे अपने आप retry नहीं किया जाएगा।",
                                        color = colors.error,
                                        fontSize = 12.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        NovaButton(
                                            text = if (isEnglishUi) "Completed in app" else "ऐप में पूरा हुआ",
                                            onClick = { selection = RecoverySelection(plan.id, step, true) }
                                        )
                                        NovaButton(
                                            text = if (isEnglishUi) "Did not happen" else "नहीं हुआ",
                                            type = NovaButtonType.TEXT,
                                            onClick = { selection = RecoverySelection(plan.id, step, false) }
                                        )
                                    }
                                }
                            }
                        }
                        if (plan.steps.any { it.state == CommandStepState.PENDING }) {
                            NovaButton(
                                text = if (isEnglishUi) "Cancel remaining steps" else "बाकी steps रद्द करें",
                                type = NovaButtonType.TEXT,
                                onClick = {
                                    if (journal.cancelPending(plan.id)) refreshToken++ else error = if (isEnglishUi) "Pending steps could not be cancelled." else "Pending steps cancel नहीं हो सके।"
                                }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        selection?.let { chosen ->
            AlertDialog(
                onDismissRequest = { selection = null },
                title = { Text(if (isEnglishUi) { if (chosen.completed) "Verify task completion" else "Was the task not executed?" } else { if (chosen.completed) "Task पूरा verify करें" else "Task execute नहीं हुआ?" }) },
                text = {
                    Text(
                        if (chosen.completed)
                            if (isEnglishUi) "Have you opened the target app and checked the actual result? This only updates the journal; it will not run any action." else "क्या आपने target app में जाकर action का वास्तविक परिणाम देख लिया है? इससे केवल journal update होगा, कोई action नहीं चलेगा।"
                        else
                            if (isEnglishUi) "Have you checked the target app and confirmed that the action did not happen? It will be recorded as blocked; it will not run again automatically." else "क्या आपने target app में जाँचकर पुष्टि की है कि action हुआ ही नहीं? इसे blocked दर्ज किया जाएगा; दोबारा execution अपने आप नहीं होगा।"
                    )
                },
                confirmButton = {
                    NovaButton(text = if (isEnglishUi) "Yes, confirm" else "हाँ, पुष्टि की", onClick = {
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
                        if (saved == null) error = if (isEnglishUi) "Recovery update could not be saved. The task remains unresolved." else "Recovery update save नहीं हुआ। Task unresolved ही रहेगा।" else refreshToken++
                    })
                },
                dismissButton = {
                    NovaButton(text = if (isEnglishUi) "Cancel" else "रद्द करें", type = NovaButtonType.TEXT, onClick = { selection = null })
                }
            )
        }
    }
}
