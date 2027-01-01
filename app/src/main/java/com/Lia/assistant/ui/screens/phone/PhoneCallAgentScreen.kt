package com.Lia.assistant.ui.screens.phone
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.EdesyCallAgentClient
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.TelephonyGatewayStore
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun PhoneCallAgentScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val assistantName = NovaPreferences.getString(context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME).trim().ifBlank { AssistantBrand.FULL_NAME }
    val scope = rememberCoroutineScope()
    var savedGateway by remember { mutableStateOf(TelephonyGatewayStore.get(context)) }
    var backendUrl by remember { mutableStateOf("") }
    var gatewayToken by remember { mutableStateOf("") }
    val effectiveGatewayUrl = backendUrl.trim().ifBlank { savedGateway.baseUrl }
    val effectiveGatewayToken = gatewayToken.ifBlank { savedGateway.token }
    var loading by remember { mutableStateOf(false) }
    var resultText by remember {
        mutableStateOf(savedGateway.readError ?: if (isEnglishUi) "Backend readiness has not been checked yet." else "बैकएंड की तैयारी अभी जाँची नहीं गई है।")
    }
    var callRows by remember { mutableStateOf(emptyList<String>()) }

    fun runRequest(request: suspend () -> JSONObject, onSuccess: (JSONObject) -> Unit) {
        if (loading) return
        scope.launch {
            loading = true
            try {
                onSuccess(request())
            } catch (error: Exception) {
                resultText = error.message ?: if (isEnglishUi) "Phone Call Agent request failed." else "फोन कॉल एजेंट अनुरोध विफल हुआ।"
            } finally {
                loading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().nightSky().navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = if (isEnglishUi) "Phone Call Agent" else "फोन कॉल एजेंट",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .size(68.dp)
                        .background(
                            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(colors.accent.copy(alpha = 0.9f), colors.accent.copy(alpha = 0.35f))
                            ),
                            shape = androidx.compose.foundation.shape.CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(30.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (isEnglishUi) "$assistantName Call Agent" else "$assistantName कॉल एजेंट", color = colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(if (isEnglishUi) "Live call control center" else "लाइव कॉल नियंत्रण केंद्र", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text(
                        if (savedGateway.baseUrl.isNotBlank() && savedGateway.token.isNotBlank()) { if (isEnglishUi) "Secure gateway details are saved on this phone" else "सुरक्षित गेटवे विवरण इस फ़ोन पर सेव हैं" }
                        else if (isEnglishUi) "Secure gateway setup is required" else "सुरक्षित गेटवे सेटअप आवश्यक है",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Call, contentDescription = null, tint = colors.accent)
                    Text(if (isEnglishUi) "AI incoming-call routing" else "AI इनकमिंग कॉल रूटिंग", color = colors.textPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp), fontSize = 13.sp)
                }
                Text(
                    if (isEnglishUi) "The caller first calls your Jio SIM. If you do not answer, the telecom network forwards the call to the Edesy DID, where $assistantName handles the conversation. This feature does not intercept SIM audio through Android." else "कॉलर पहले आपके Jio SIM पर कॉल करेगा। जवाब न देने पर टेलीकॉम नेटवर्क कॉल को Edesy DID पर फ़ॉरवर्ड करेगा, जहाँ $assistantName बातचीत संभालेगी। यह सुविधा Android के ज़रिए SIM ऑडियो को इंटरसेप्ट नहीं करती।",
                    color = colors.textSecondary, fontSize = 13.sp
                )
                Text(
                    if (isEnglishUi) "Configure the Edesy DID and incoming Media Stream first. Do not enable Jio call forwarding until audio has been tested successfully in both directions." else "पहले Edesy DID और इनकमिंग Media Stream कॉन्फ़िगर करें। दोनों तरफ़ की आवाज़ का परीक्षण सफल होने से पहले Jio कॉल फ़ॉरवर्डिंग चालू न करें।",
                    color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "01  •  Secure gateway" else "01  •  सुरक्षित गेटवे", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                NovaTextField(value = backendUrl, onValueChange = { backendUrl = it },
                    modifier = Modifier.fillMaxWidth(), placeholder = savedGateway.baseUrl.ifBlank { com.Lia.assistant.data.VoiceGatewaySettings.DEFAULT_BASE_URL })
                NovaTextField(value = gatewayToken, onValueChange = { gatewayToken = it },
                    modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Backend GATEWAY_TOKEN" else "बैकएंड GATEWAY_TOKEN", secret = true)
                Text(
                    if (isEnglishUi) "The URL and gateway token are stored in encrypted storage protected by Android Keystore on this phone." else "URL और गेटवे टोकन इस फ़ोन पर Android Keystore-सुरक्षित एन्क्रिप्टेड स्टोरेज में रखे जाते हैं।",
                    color = colors.textSecondary, fontSize = 12.sp
                )
                NovaButton(text = if (isEnglishUi) "Save secure connection" else "सुरक्षित कनेक्शन सेव करें", onClick = {
                    try {
                        require(backendUrl.isNotBlank() && gatewayToken.isNotBlank()) { if (isEnglishUi) "Enter both the URL and gateway token to save." else "सेव करने के लिए URL और गेटवे टोकन दोनों दर्ज करें।" }
                        TelephonyGatewayStore.save(context, backendUrl.trim(), gatewayToken)
                        savedGateway = TelephonyGatewayStore.get(context)
                        resultText = if (isEnglishUi) "Backend connection saved securely." else "बैकएंड कनेक्शन सुरक्षित रूप से सेव हुआ।"
                    } catch (error: Exception) {
                        resultText = error.message ?: if (isEnglishUi) "Could not save the backend connection." else "बैकएंड कनेक्शन सेव नहीं हो सका।"
                    }
                }, modifier = Modifier.fillMaxWidth())
                NovaButton(text = if (isEnglishUi) "Remove saved connection" else "सेव किया कनेक्शन हटाएँ", onClick = {
                    try {
                        TelephonyGatewayStore.clear(context)
                        savedGateway = TelephonyGatewayStore.get(context)
                        backendUrl = ""
                        gatewayToken = ""
                        callRows = emptyList()
                        resultText = if (isEnglishUi) "Saved backend URL and gateway token were removed." else "सेव किया गया बैकएंड URL और गेटवे टोकन हटा दिए गए।"
                    } catch (error: Exception) {
                        resultText = error.message ?: if (isEnglishUi) "Could not remove the saved backend connection." else "सेव किया गया बैकएंड कनेक्शन हटाया नहीं जा सका।"
                    }
                }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "02  •  Live audio readiness" else "02  •  लाइव ऑडियो तैयारी", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                Text(resultText, color = colors.textSecondary, fontSize = 13.sp)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(text = if (isEnglishUi) "Check readiness" else "तैयारी जाँचें", onClick = {
                        runRequest({ EdesyCallAgentClient.status(effectiveGatewayUrl, effectiveGatewayToken) }) { body ->
                            val missing = body.optJSONArray("missing")
                            val missingText = (0 until (missing?.length() ?: 0)).mapNotNull { missing?.optString(it) }
                            resultText = buildString {
                                append(if (isEnglishUi) "Provider configured: " else "प्रदाता कॉन्फ़िगर है: ").append(body.optBoolean("configured"))
                                append(if (isEnglishUi) "\nPreflight ready: " else "\nप्री-फ़्लाइट तैयार: ").append(body.optBoolean("preflightReady"))
                                append(if (isEnglishUi) "\nAI name: " else "\nAI का नाम: ").append(assistantName)
                                val history = body.optJSONObject("callHistory")
                                append(if (isEnglishUi) "\nEncrypted durable call history: " else "\nएन्क्रिप्टेड स्थायी कॉल इतिहास: ").append(if (history?.optBoolean("durable") == true) { if (isEnglishUi) "Ready" else "तैयार" } else { if (isEnglishUi) "Not configured" else "कॉन्फ़िगर नहीं है" })
                                val historyMissing = history?.optJSONArray("missing")
                                if (historyMissing != null && historyMissing.length() > 0) append(if (isEnglishUi) "\nMissing secrets required for call history: " else "\nकॉल इतिहास के लिए आवश्यक secrets नहीं मिले: ").append((0 until historyMissing.length()).joinToString(", ") { historyMissing.optString(it) })
                                val historyError = history?.optString("error").orEmpty()
                                if (historyError.isNotBlank()) append(if (isEnglishUi) "\nCall history error: " else "\nकॉल इतिहास त्रुटि: ").append(historyError)
                                if (missingText.isNotEmpty()) append(if (isEnglishUi) "\nProvider configuration incomplete: " else "\nप्रदाता कॉन्फ़िगरेशन अधूरा: ").append(missingText.joinToString(", "))
                                append("\n").append(body.optString("note"))
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !loading)
                    NovaButton(text = if (isEnglishUi) "Run preflight checks" else "प्री-फ्लाइट जाँच चलाएँ", onClick = {
                        runRequest({ EdesyCallAgentClient.preflight(effectiveGatewayUrl, effectiveGatewayToken) }) { body ->
                            val steps = body.optJSONArray("steps")
                            val details = (0 until (steps?.length() ?: 0)).mapNotNull { index ->
                                val step = steps?.optJSONObject(index) ?: return@mapNotNull null
                                "${step.optString("step")}: ${if (step.optBoolean("ok")) { if (isEnglishUi) "Passed" else "सफल" } else { if (isEnglishUi) "Failed" else "विफल" }} — ${step.optString("detail")}"
                            }
                            resultText = (if (isEnglishUi) "Edesy audio preflight: " else "Edesy ऑडियो प्री-फ़्लाइट: ") + (if (body.optBoolean("ok")) { if (isEnglishUi) "Passed" else "सफल" } else { if (isEnglishUi) "Not ready" else "तैयार नहीं" }) + "\n" + details.joinToString("\n")
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !loading)
                }
                NovaButton(text = if (isEnglishUi) "Refresh call history" else "कॉल इतिहास रीफ़्रेश करें", onClick = {
                    runRequest({ EdesyCallAgentClient.calls(effectiveGatewayUrl, effectiveGatewayToken) }) { body ->
                        val calls = body.optJSONArray("calls")
                        callRows = (0 until (calls?.length() ?: 0)).mapNotNull { index ->
                            val item = calls?.optJSONObject(index) ?: return@mapNotNull null
                            buildString {
                                append(item.optString("startedAt", if (isEnglishUi) "Time unavailable" else "समय उपलब्ध नहीं"))
                                append(" • ").append(item.optString("caller", if (isEnglishUi) "Unknown caller" else "अज्ञात कॉलर"))
                                append(" • ").append(item.optString("status", if (isEnglishUi) "Unknown" else "अज्ञात"))
                                val transcript = item.optJSONArray("transcript")
                                append(if (isEnglishUi) " • Transcript: " else " • ट्रांसक्रिप्ट: ").append(transcript?.length() ?: 0).append(" पंक्तियाँ")
                                val summary = item.optString("summary").trim()
                                if (summary.isNotBlank()) append(if (isEnglishUi) "\nSummary: " else "\nसारांश: ").append(summary.take(500))
                            }
                        }
                        resultText = (if (isEnglishUi) "Loaded ${callRows.size} recent call entries. Storage: " else "हाल की ${callRows.size} कॉल प्रविष्टियाँ लोड हुईं। स्टोरेज: ") + (if (body.optBoolean("durable")) "Encrypted Firestore" else if (isEnglishUi) "Durable storage unavailable" else "स्थायी स्टोरेज उपलब्ध नहीं") + "." + if (body.optString("warning").isNotBlank()) "\n" + body.optString("warning") else ""
                    }
                }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY, enabled = !loading)
                if (loading) Text(if (isEnglishUi) "Connecting securely…" else "सुरक्षित कनेक्शन हो रहा है…", color = colors.accent, fontSize = 12.sp)
            }
        }

        if (callRows.isNotEmpty()) {
            NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isEnglishUi) "03  •  Recent AI calls" else "03  •  हाल की AI कॉल", color = colors.textPrimary, fontWeight = FontWeight.Bold)
                    callRows.forEach { Text(it, color = colors.textSecondary, fontSize = 12.sp) }
                }
            }
        }

        Text(
            if (isEnglishUi) "Safety: Call forwarding is controlled by Jio, not this app. Keep unconditional forwarding disabled. First test two-way audio and call termination on the Edesy number; only then ask Jio to enable forwarding after a ring delay when the call is unanswered." else "सुरक्षा: कॉल फ़ॉरवर्डिंग Jio नियंत्रित करता है, यह ऐप नहीं। बिना शर्त फ़ॉरवर्डिंग बंद रखें। पहले Edesy नंबर पर दोनों तरफ़ की आवाज़ और कॉल समाप्त करने का परीक्षण करें; उसके बाद Jio से रिंग विलंब के साथ केवल जवाब न मिलने पर फ़ॉरवर्डिंग चालू करने को कहें।",
            color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 24.dp)
        )
    }
}
