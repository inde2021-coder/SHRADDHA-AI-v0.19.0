package com.Lia.assistant.ui.screens.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import `in`.shraddha.ai.link.WorkflowProgressSnapshot

@Composable
fun WorkflowProgressCard(
    snapshot: WorkflowProgressSnapshot?,
    relayConnected: Boolean,
    onResume: (() -> Unit)? = null,
    onOpenRecoveryList: (() -> Unit)? = null
) {
    val colors = LocalNovaColors.current
    NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
        Text("LIVE WORKFLOW", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(if (relayConnected) "Secure relay connected" else "Relay disconnected • waiting for automatic reconnect",
            color = if (relayConnected) Color(0xFF58D6A5) else Color(0xFFFFB86B), fontSize = 10.sp)
        if (snapshot == null) {
            Text("Windows workflow शुरू होने पर यहाँ live progress, step updates और recovery status दिखाई देंगे。",
                color = colors.textSecondary, fontSize = 12.sp)
            return@NovaGlassCard
        }
        val statusLabel = when (snapshot.status) {
            "queued" -> "Queued"
            "running" -> "Running on Windows"
            "completed" -> "Completed"
            "interrupted" -> "Interrupted • Resume available"
            "cancelled" -> "Cancelled"
            "failed" -> "Failed"
            "unavailable" -> "Windows recovery unavailable"
            else -> "Needs review"
        }
        val statusColor = when (snapshot.status) {
            "completed" -> Color(0xFF58D6A5)
            "running" -> colors.accent
            "failed", "interrupted", "needs_review" -> Color(0xFFFFB86B)
            else -> colors.textSecondary
        }
        Text(statusLabel, color = statusColor, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("${snapshot.completedSteps}/${snapshot.totalSteps} steps • ${snapshot.percent}% • ${snapshot.remainingSteps} remaining",
            color = colors.textPrimary, fontSize = 12.sp)
        Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFF263247), RoundedCornerShape(8.dp))) {
            Box(Modifier.fillMaxWidth(snapshot.percent / 100f).height(8.dp).background(statusColor, RoundedCornerShape(8.dp)))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Run ${snapshot.runId.take(10)}…", color = colors.textTertiary, fontSize = 9.sp)
            Text("Revision ${snapshot.revision}", color = colors.textTertiary, fontSize = 9.sp)
        }
        snapshot.activeStep?.let { Text("Active step: $it", color = colors.textPrimary, fontSize = 11.sp) }
        snapshot.nextStep?.let { Text("Next step: $it", color = colors.textSecondary, fontSize = 11.sp) }
        if (snapshot.outputNames.isNotEmpty()) {
            Text("Created outputs", color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            snapshot.outputNames.forEach { Text("• $it", color = colors.textSecondary, fontSize = 10.sp) }
        }
        val isBrowserWorkflow = snapshot.workflowId == "browser-run"
        if (snapshot.recoverable && isBrowserWorkflow) {
            Text("Browser recovery checkpoint is saved on Windows. Android shows progress only; repeat the same browser workflow request to reopen it, inspect the current page and approve each action locally.",
                color = Color(0xFFFFB86B), fontSize = 10.sp)
        } else if (snapshot.recoverable) {
            Text("Recovery checkpoint available on Windows. Resume requires a fresh Windows preview and local approval.",
                color = Color(0xFFFFB86B), fontSize = 10.sp)
        }
        if (!isBrowserWorkflow && snapshot.recoverable && onResume != null) {
            androidx.compose.material3.Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
                Text("Prepare Resume Command")
            }
        }
        if (!isBrowserWorkflow && onOpenRecoveryList != null) {
            androidx.compose.material3.OutlinedButton(onClick = onOpenRecoveryList, modifier = Modifier.fillMaxWidth()) {
                Text("Prepare Recovery List Command")
            }
        }
        Text("Updated ${java.text.DateFormat.getTimeInstance().format(java.util.Date(snapshot.updatedAtMillis))}",
            color = colors.textTertiary, fontSize = 9.sp)
    }
}