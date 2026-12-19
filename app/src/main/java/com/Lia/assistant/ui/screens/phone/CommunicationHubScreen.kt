package com.Lia.assistant.ui.screens.phone

import android.content.Intent
import com.Lia.assistant.action.MessageReviewActivity
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky

@Composable
fun CommunicationHubScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    var channel by remember { mutableStateOf("whatsapp") }
    var recipient by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("SMS/WhatsApp messages are sent only after you review and confirm the exact recipient and text.") }

    Column(
        Modifier.fillMaxSize().nightSky().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "COMMUNICATION HUB", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("CHANNEL", color = colors.accent)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = channel == "whatsapp", onClick = { channel = "whatsapp"; confirmed = false }, enabled = true, label = { Text("WhatsApp") })
                    FilterChip(selected = channel == "sms", onClick = { channel = "sms"; confirmed = false }, enabled = true, label = { Text("SMS") })
                }
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it.take(16); confirmed = false },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Recipient number (+country code)") },
                    placeholder = { Text("+919876543210") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(4000); confirmed = false },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Message") },
                    minLines = 4
                )
                Text("${message.length}/4000 • E.164 number required", color = colors.textSecondary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = true)
                    Text(
                        "I reviewed this exact recipient and message and authorize opening the final review.",
                        modifier = Modifier.weight(1f),
                        color = colors.textSecondary
                    )
                }
                NovaButton(
                    text = "OPEN FINAL MESSAGE REVIEW",
                    enabled = confirmed && recipient.trim().matches(Regex("^\\+[1-9][0-9]{7,14}$")) && message.isNotBlank(),
                    onClick = {
                        if (!confirmed) return@NovaButton
                        val review = Intent(context, MessageReviewActivity::class.java).apply {
                            putExtra(MessageReviewActivity.EXTRA_CHANNEL, channel)
                            putExtra(MessageReviewActivity.EXTRA_RECIPIENT, recipient.trim())
                            putExtra(MessageReviewActivity.EXTRA_BODY, message)
                        }
                        runCatching { context.startActivity(review) }
                            .onSuccess {
                                confirmed = false
                                status = "Final review opened. Provider send happens only after the separate confirmation on that screen."
                            }
                            .onFailure { status = "Could not open final review: ${it.message ?: "unknown error"}" }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(status, color = colors.textSecondary)
                Text(
                    "Final review uses one-time approval and the password-authenticated provider gateway. Delivery depends on configured Twilio credentials and, for WhatsApp, approved templates and the recipient messaging window.",
                    color = colors.textSecondary
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PHONE CALL", color = colors.accent)
                Text("This opens the Android dialer with the number filled in. You review and place the call in the phone app.", color = colors.textSecondary)
                NovaButton(
                    text = "OPEN DIALER",
                    enabled = recipient.trim().matches(Regex("^\\+[1-9][0-9]{7,14}$")),
                    onClick = {
                        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(recipient.trim())))
                        runCatching { context.startActivity(dial) }
                            .onFailure { status = "Dialer could not be opened: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                Text("AI inbound call routing and in-call controls remain in Phone Call Agent.", color = colors.textSecondary)
                NovaButton(text = "OPEN PHONE CALL AGENT", onClick = { navController.navigate("phone_call_agent") },
                    modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }
}
