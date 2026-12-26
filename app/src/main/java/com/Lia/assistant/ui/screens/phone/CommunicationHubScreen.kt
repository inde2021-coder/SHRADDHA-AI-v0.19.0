package com.Lia.assistant.ui.screens.phone

import android.content.Intent
import com.Lia.assistant.action.MessageReviewActivity
import android.net.Uri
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun CommunicationHubScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    var channel by remember { mutableStateOf("whatsapp") }
    var recipient by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("SMS/WhatsApp संदेश भेजने से पहले प्राप्तकर्ता और संदेश का पूरा पाठ जाँचकर पुष्टि करें।") }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "संचार केंद्र", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("चैनल", color = colors.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = channel == "whatsapp", onClick = { channel = "whatsapp"; confirmed = false }, enabled = true, label = { Text("WhatsApp") })
                    FilterChip(selected = channel == "sms", onClick = { channel = "sms"; confirmed = false }, enabled = true, label = { Text("SMS") })
                }
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it.take(16); confirmed = false },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("+919876543210") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.take(4000); confirmed = false },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("संदेश लिखें…") },
                    minLines = 4
                )
                Text("${message.length}/4000 • E.164 फ़ॉर्मेट का नंबर ज़रूरी है", color = colors.textSecondary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, enabled = true)
                    Text("मैंने प्राप्तकर्ता और संदेश जाँच लिया है और अंतिम समीक्षा खोलने की अनुमति देता/देती हूँ।", color = colors.textSecondary)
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
                                status = "अंतिम समीक्षा खुल गई है। संदेश तभी भेजा जाएगा जब उस स्क्रीन पर अलग से पुष्टि करेंगे।"
                            }
                            .onFailure { status = "अंतिम समीक्षा नहीं खुली: ${it.message ?: "अज्ञात त्रुटि"}" }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(status, color = colors.textSecondary)
                Text(
                    "अंतिम समीक्षा में एक बार की अनुमति और Firebase-प्रमाणित प्रदाता गेटवे उपयोग होता है। संदेश पहुँचने के लिए Twilio क्रेडेंशियल और WhatsApp पर स्वीकृत टेम्पलेट व प्राप्तकर्ता की संदेश विंडो आवश्यक है।",
                    color = colors.textSecondary
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("फोन कॉल", color = colors.accent)
                Text("इससे नंबर भरा हुआ Android डायलर खुलेगा। कॉल करने से पहले फोन ऐप में विवरण जाँचें।", color = colors.textSecondary)
                NovaButton(
                    text = "डायलर खोलें",
                    enabled = recipient.trim().matches(Regex("^\\+[1-9][0-9]{7,14}$")),
                    onClick = {
                        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(recipient.trim())))
                        runCatching { context.startActivity(dial) }
                            .onFailure { status = "डायलर नहीं खुला: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                Text("AI इनकमिंग कॉल रूटिंग और कॉल नियंत्रण Phone Call Agent में उपलब्ध हैं।", color = colors.textSecondary)
                NovaButton(text = "फोन कॉल एजेंट खोलें", onClick = { navController.navigate("phone_call_agent") },
                    modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }
}
