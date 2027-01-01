package com.Lia.assistant.ui.screens.settings
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.Lia.assistant.data.ApiKeyStore
import com.Lia.assistant.data.ProviderKeyStore
import com.Lia.assistant.data.PasswordProtectedApiKeyVault
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.voice.ChatReplyResult
import com.Lia.assistant.voice.ChatTurn
import com.Lia.assistant.voice.GeminiTextClient
import com.Lia.assistant.voice.MultiProviderChatClient
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import androidx.compose.foundation.layout.navigationBarsPadding

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private data class ProviderKeyOption(
    val id: String,
    val title: String,
    val description: String,
    val createUrl: String
)

private val apiKeyProviders = listOf(
    ProviderKeyOption("GEMINI", "Google Gemini", "Google AI Studio se API key banayein.", "https://aistudio.google.com/app/apikey"),
    ProviderKeyOption("OPENAI", "OpenAI / ChatGPT", "OpenAI Platform par secret key banayein.", "https://platform.openai.com/api-keys"),
    ProviderKeyOption("GROQ", "Groq", "Groq Console se API key banayein.", "https://console.groq.com/keys"),
    ProviderKeyOption("CLAUDE", "Anthropic Claude", "Anthropic Console par API key banayein.", "https://console.anthropic.com/settings/keys"),
    ProviderKeyOption("PERPLEXITY", "Perplexity", "Perplexity API settings se key banayein.", "https://www.perplexity.ai/settings/api")
)

private fun readProviderKey(context: android.content.Context, provider: String): Boolean =
    if (provider == "GEMINI") ApiKeyStore.hasKey(context) else ProviderKeyStore.has(context, provider)

private fun maskedProviderKey(context: android.content.Context, provider: String): String? {
    val saved = if (provider == "GEMINI") ApiKeyStore.getKey(context) else ProviderKeyStore.get(context, provider)
    return saved.takeIf { it.isNotBlank() }?.let { "Saved key: ••••••••${it.takeLast(4)}" }
}

private fun saveProviderKey(context: android.content.Context, provider: String, value: String) {
    if (provider == "GEMINI") ApiKeyStore.saveKey(context, value)
    else ProviderKeyStore.save(context, provider, value)
}

private fun clearProviderKey(context: android.content.Context, provider: String) {
    saveProviderKey(context, provider, "")
}


private fun testSavedProviderKey(context: android.content.Context, provider: String): String {
    val startedAt = System.currentTimeMillis()
    val instruction = "You are a provider connectivity check. Reply with exactly the word OK."
    val prompt = "Reply with exactly the word OK."
    val history = listOf(ChatTurn(isUser = true, text = prompt))
    val result = if (provider == "GEMINI") {
        val key = ApiKeyStore.getKey(context)
        if (key.isBlank()) return "GEMINI API key is missing."
        GeminiTextClient.reply(context, key, instruction, history)
    } else {
        MultiProviderChatClient.reply(context, provider, instruction, history)
    }
    return when (result) {
        is ChatReplyResult.Success -> {
            if (result.text.isBlank()) error("$provider returned an empty connection-test reply.")
            val model = result.tokenUsage?.model ?: "not reported by provider response"
            "HTTP=2xx; model=$model; response=received; durationMs=${System.currentTimeMillis() - startedAt}"
        }
        is ChatReplyResult.Error -> error(result.message)
    }
}

private fun safeDiagnosticText(value: String, secrets: List<String> = emptyList()): String {
    var sanitized = value
    secrets.filter { it.isNotBlank() }.forEach { secret -> sanitized = sanitized.replace(secret, "[REDACTED_SECRET]") }
    return sanitized
        .replace(Regex("(?i)(authorization|api[-_ ]?key|gateway[-_ ]?token|x-goog-api-key)\\s*[:=]\\s*[^\\s,;]+"), "$1=[REDACTED]")
        .replace(Regex("(?i)\\b(AIza[0-9A-Za-z_-]{12,}|sk-[0-9A-Za-z_-]{12,}|gsk_[0-9A-Za-z_-]{12,}|pplx-[0-9A-Za-z_-]{12,}|sk-ant-[0-9A-Za-z_-]{12,})\\b"), "[REDACTED_KEY]")
        .take(700)
}

private fun buildApiDiagnosticReport(context: Context, configured: Map<String, Boolean>, testStatus: Map<String, String>): String {
    val packageInfo = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val gateway = VoiceGatewaySettings.get(context)
    val gatewayHost = runCatching { java.net.URI(gateway.baseUrl).host }.getOrNull().orEmpty()
    val savedSecrets = apiKeyProviders.mapNotNull { provider ->
        runCatching { if (provider.id == "GEMINI") ApiKeyStore.getKey(context) else ProviderKeyStore.get(context, provider.id) }.getOrNull()
    } + listOf(gateway.gatewayToken)
    return buildString {
        appendLine("Shraddha AI — API डायग्नोस्टिक रिपोर्ट")
        appendLine("Generated: " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", java.util.Locale.US).format(java.util.Date()))
        appendLine("App version: " + (packageInfo?.versionName ?: "unknown") + " (" + (packageInfo?.versionCode ?: 0) + ")")
        appendLine("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
        appendLine("Device: " + Build.MANUFACTURER + " " + Build.MODEL)
        appendLine()
        appendLine("Provider checks (keys are never included):")
        apiKeyProviders.forEach { provider ->
            appendLine("- " + provider.id + ": keySaved=" + (configured[provider.id] == true) + "; lastTest=" + safeDiagnosticText(testStatus[provider.id].orEmpty().ifBlank { "Not tested in this session" }, savedSecrets))
        }
        appendLine()
        appendLine("Secure backend:")
        appendLine("- configured=" + (gateway.baseUrl.isNotBlank() && gateway.gatewayToken.isNotBlank() && gateway.readError == null))
        appendLine("- host=" + gatewayHost.ifBlank { "not set" })
        appendLine("- settingsReadError=" + (gateway.readError?.let { safeDiagnosticText(it, savedSecrets) } ?: "none"))
        appendLine()
        appendLine("Privacy: API keys, gateway token, request prompts and response content are excluded.")
    }
}
@Composable
fun ApiKeysScreen(navController: NavController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    var vaultAccess by remember { mutableStateOf(PasswordProtectedApiKeyVault.isConfigured(context) && PasswordProtectedApiKeyVault.isUnlocked()) }

    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val wasSecure = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!wasSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    vaultAccess = PasswordProtectedApiKeyVault.isConfigured(context) && PasswordProtectedApiKeyVault.isUnlocked()
                }
                Lifecycle.Event.ON_STOP -> {
                    // Remove the key editor and lock immediately when this Activity backgrounds.
                    PasswordProtectedApiKeyVault.lock()
                    vaultAccess = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            PasswordProtectedApiKeyVault.lock()
        }
    }

    if (!vaultAccess) {
        Column(modifier = modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
                Text(if (isEnglishUi) "Unlock AI API keys" else "AI API कुंजियाँ अनलॉक करें", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            ApiKeyVaultPanel(context) { vaultAccess = it }
        }
        return
    }
    val keyReadWarnings = remember { mutableStateMapOf<String, String>() }
    val configured = remember {
        mutableStateMapOf<String, Boolean>().apply {
            apiKeyProviders.forEach { provider ->
                val result = runCatching { readProviderKey(context, provider.id) }
                put(provider.id, result.getOrDefault(false))
                result.exceptionOrNull()?.let {
                    keyReadWarnings[provider.id] = "Saved key could not be decrypted. Re-enter the key if this device's Keystore was reset."
                }
            }
        }
    }
    val savedKeyHints = remember {
        mutableStateMapOf<String, String>().apply {
            apiKeyProviders.forEach { provider ->
                runCatching { maskedProviderKey(context, provider.id) }
                    .getOrNull()?.let { put(provider.id, it) }
            }
        }
    }
    val inputs = remember { mutableStateMapOf<String, String>() }
    val revealed = remember { mutableStateMapOf<String, Boolean>() }
    val testStatus = remember { mutableStateMapOf<String, String>() }
    val testing = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    var diagnosticReport by remember { mutableStateOf("") }
    var savedGateway by remember { mutableStateOf(VoiceGatewaySettings.get(context)) }
    var gatewayBaseUrl by remember { mutableStateOf("") }
    val effectiveGatewayBaseUrl = gatewayBaseUrl.trim().ifBlank { savedGateway.baseUrl.ifBlank { VoiceGatewaySettings.DEFAULT_BASE_URL } }
    var gatewayToken by remember { mutableStateOf("") }
    val effectiveGatewayToken = gatewayToken.ifBlank { savedGateway.gatewayToken }
    var gatewayStatus by remember {
        mutableStateOf(savedGateway.readError ?: if (savedGateway.gatewayToken.isBlank()) {
            if (isEnglishUi) "Backend URL ready. Get your GATEWAY_TOKEN from Render and save it here." else "Backend URL ready. Render se GATEWAY_TOKEN lekar yahan save karein."
        } else {
            if (isEnglishUi) "Saved gateway settings ready. Run Test connection." else "Saved gateway settings ready. Test Connection chalayein."
        })
    }
    var gatewayTesting by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize().nightSky()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
            Column {
                Text(if (isEnglishUi) "AI API Keys" else "AI API कुंजियाँ", color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(if (isEnglishUi) "Create an API key on the provider's website and add it here securely." else "प्रदाता की वेबसाइट पर API key बनाएँ और यहाँ सुरक्षित रूप से जोड़ें।", color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        ApiKeyVaultPanel(context) { vaultAccess = it }
        Spacer(Modifier.height(12.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, elevation = 5.dp) {
            Text(
                "API keys are saved in encrypted phone storage. Test Connection checks this provider key directly. Live microphone voice uses the separate Secure Backend settings below; a provider key alone does not configure the voice gateway. Never share your key or add it to screenshots.",
                color = colors.textSecondary,
                fontSize = 13.sp
            )
        }
        Spacer(Modifier.height(12.dp))

        apiKeyProviders.forEach { provider ->
            NovaGlassCard(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                cornerRadius = 20.dp,
                elevation = 6.dp
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Key, contentDescription = null, tint = colors.accent)
                        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(provider.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text(provider.description, color = colors.textSecondary, fontSize = 12.sp)
                            keyReadWarnings[provider.id]?.let { warning ->
                                Text(warning, color = colors.error, fontSize = 12.sp)
                            }
                        }
                        if (configured[provider.id] == true) {
                            Icon(Icons.Default.CheckCircle, contentDescription = if (isEnglishUi) "API key saved" else "API key सेव हो गई", tint = colors.accent)
                        }
                    }
                    OutlinedTextField(
                        value = inputs[provider.id].orEmpty(),
                        onValueChange = { inputs[provider.id] = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(if (configured[provider.id] == true) { if (isEnglishUi) "Enter a new API key" else "नई API key दर्ज करें" } else if (isEnglishUi) "Paste API key" else "API कुंजी पेस्ट करें") },
                        visualTransformation = if (revealed[provider.id] == true) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { revealed[provider.id] = revealed[provider.id] != true }) {
                                Icon(
                                    if (revealed[provider.id] == true) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (revealed[provider.id] == true) { if (isEnglishUi) "Hide key" else "कुंजी छिपाएँ" } else if (isEnglishUi) "Show key" else "कुंजी दिखाएँ"
                                )
                            }
                        }
                    )
                    Text(
                        text = savedKeyHints[provider.id]
                            ?: if (configured[provider.id] == true) { if (isEnglishUi) "Key is stored securely on this phone. Enter a new key to replace it." else "कुंजी इस फ़ोन पर सुरक्षित रूप से सेव है। बदलने के लिए नई कुंजी दर्ज करें।" }
                            else if (isEnglishUi) "The key stays hidden while typing. Tap the eye icon to reveal it." else "टाइप करते समय कुंजी छिपी रहती है। देखने के लिए आँख वाले आइकन पर टैप करें।",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NovaButton(
                            text = if (isEnglishUi) "Save key" else "कुंजी सेव करें",
                            onClick = {
                                val key = inputs[provider.id].orEmpty().trim()
                                if (key.isBlank()) {
                                    Toast.makeText(context, if (isEnglishUi) "Paste the ${provider.title} API key first." else "पहले ${provider.title} की API कुंजी पेस्ट करें।", Toast.LENGTH_SHORT).show()
                                } else {
                                    runCatching { saveProviderKey(context, provider.id, key) }
                                        .onSuccess {
                                            configured[provider.id] = true
                                            savedKeyHints[provider.id] = "Saved key: ••••••••${key.takeLast(4)}"
                                            keyReadWarnings.remove(provider.id)
                                            inputs[provider.id] = ""
                                            revealed[provider.id] = false
                                            Toast.makeText(context, if (isEnglishUi) "${provider.title} API key saved securely." else "${provider.title} की API कुंजी सुरक्षित रूप से सेव हुई।", Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure {
                                            Toast.makeText(context, if (isEnglishUi) "Key was not saved: ${it.localizedMessage ?: "Unknown error"}" else "कुंजी सेव नहीं हुई: ${it.localizedMessage ?: "अज्ञात त्रुटि"}", Toast.LENGTH_LONG).show()
                                        }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        NovaButton(
                            text = if (isEnglishUi) "Remove" else "हटाएँ",
                            type = NovaButtonType.SECONDARY,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                runCatching { clearProviderKey(context, provider.id) }
                                    .onSuccess {
                                        configured[provider.id] = false
                                        savedKeyHints.remove(provider.id)
                                        keyReadWarnings.remove(provider.id)
                                        inputs[provider.id] = ""
                                        Toast.makeText(context, if (isEnglishUi) "${provider.title} key removed." else "${provider.title} की कुंजी हटा दी गई।", Toast.LENGTH_SHORT).show()
                                    }
                                    .onFailure {
                                        Toast.makeText(context, if (isEnglishUi) "Could not remove the key." else "Key हटाई नहीं जा सकी।", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        )
                    }
                    NovaButton(
                        text = if (testing[provider.id] == true) { if (isEnglishUi) "Testing…" else "जाँच हो रही है…" } else if (isEnglishUi) "Test connection" else "कनेक्शन जाँचें",
                        type = NovaButtonType.SECONDARY,
                        onClick = {
                            testing[provider.id] = true
                            testStatus[provider.id] = if (isEnglishUi) "A small request will be sent to the provider; usage charges may apply." else "प्रदाता को एक छोटा अनुरोध भेजा जा रहा है; उपयोग शुल्क लग सकता है।"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        testSavedProviderKey(context, provider.id)
                                    }
                                }
                                testStatus[provider.id] = result.fold(
                                    onSuccess = { details -> if (isEnglishUi) "Connection successful: $details" else "कनेक्शन सफल: $details" },
                                    onFailure = { error -> if (isEnglishUi) "Connection failed: ${error.message ?: "Unknown provider error"}" else "कनेक्शन विफल: ${error.message ?: "अज्ञात प्रदाता त्रुटि"}" }
                                )
                                testing[provider.id] = false
                            }
                        },
                        enabled = configured[provider.id] == true && testing[provider.id] != true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    testStatus[provider.id]?.takeIf { it.isNotBlank() }?.let { message ->
                        Text(
                            message,
                            color = when { message.startsWith(if (isEnglishUi) "Connection successful" else "कनेक्शन सफल") -> colors.success; message.startsWith(if (isEnglishUi) "Connection failed" else "कनेक्शन विफल") -> colors.error; else -> colors.textSecondary },
                            fontSize = 12.sp
                        )
                    }
                    NovaButton(
                        text = if (isEnglishUi) "Create API key" else "API कुंजी बनाएँ",
                        icon = Icons.Default.OpenInNew,
                        type = NovaButtonType.SECONDARY,
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.createUrl)))
                            }.onFailure {
                                Toast.makeText(context, if (isEnglishUi) "Could not open the provider website." else "प्रदाता की वेबसाइट नहीं खुल सकी।", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (configured[provider.id] == true) { if (isEnglishUi) "Status: key securely saved on this device • full key remains hidden" else "स्थिति: कुंजी इस डिवाइस पर सुरक्षित सेव है • पूरी कुंजी छिपी रहेगी" } else if (isEnglishUi) "Status: no API key added" else "स्थिति: API कुंजी नहीं जोड़ी गई",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        NovaGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, elevation = 5.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEnglishUi) "Shraddha secure backend gateway" else "श्रद्धा सुरक्षित बैकएंड गेटवे", color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    if (isEnglishUi) "Android and Web use this shared central backend. The HTTPS URL is prefilled. Save the private GATEWAY_TOKEN from Render only in this encrypted phone setting; never put it in APK source or screenshots." else "Android और Web इसी साझा केंद्रीय बैकएंड का उपयोग करते हैं। HTTPS URL पहले से भरा है। Render से मिला निजी GATEWAY_TOKEN केवल इस एन्क्रिप्टेड फ़ोन सेटिंग में सेव करें; इसे APK सोर्स या स्क्रीनशॉट में न रखें।",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = gatewayBaseUrl,
                    onValueChange = { gatewayBaseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(VoiceGatewaySettings.DEFAULT_BASE_URL) }
                )
                OutlinedTextField(
                    value = gatewayToken,
                    onValueChange = { gatewayToken = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isEnglishUi) "Paste the private token from Render" else "Render से मिला निजी टोकन पेस्ट करें") },
                    visualTransformation = PasswordVisualTransformation()
                )
                Text(gatewayStatus, color = if (gatewayStatus.startsWith(if (isEnglishUi) "Connection successful" else "कनेक्शन सफल") || gatewayStatus.startsWith(if (isEnglishUi) "Backend connected" else "बैकएंड जुड़ गया")) colors.success else colors.textSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NovaButton(
                        text = if (isEnglishUi) "Save gateway" else "गेटवे सेव करें",
                        onClick = {
                            VoiceGatewaySettings.save(context, effectiveGatewayBaseUrl, effectiveGatewayToken)
                                .onSuccess { savedGateway = VoiceGatewaySettings.get(context); gatewayBaseUrl = ""; gatewayToken = ""; gatewayStatus = if (isEnglishUi) "Gateway settings were saved encrypted on this phone." else "गेटवे सेटिंग्स इस फ़ोन पर एन्क्रिप्ट करके सेव हुईं।" }
                                .onFailure { gatewayStatus = if (isEnglishUi) "Save failed: " + (it.localizedMessage ?: "Invalid gateway settings") else "सेव विफल: " + (it.localizedMessage ?: "Invalid gateway settings") }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    NovaButton(
                        text = if (gatewayTesting) { if (isEnglishUi) "Testing…" else "जाँच हो रही है…" } else if (isEnglishUi) "Test connection" else "कनेक्शन जाँचें",
                        type = NovaButtonType.SECONDARY,
                        onClick = {
                            if (!gatewayTesting) {
                                gatewayTesting = true
                                gatewayStatus = if (isEnglishUi) "Checking HTTPS status, gateway token, and provider configuration…" else "HTTPS स्थिति, गेटवे टोकन और प्रदाता कॉन्फ़िगरेशन जाँचे जा रहे हैं…"
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        VoiceGatewaySettings.save(context, effectiveGatewayBaseUrl, effectiveGatewayToken)
                                    }
                                    val result = saved.fold(
                                        onSuccess = {
                                            withContext(Dispatchers.IO) {
                                                runCatching { VoiceGatewaySettings.testConnection(context) }
                                            }
                                        },
                                        onFailure = { Result.failure(it) }
                                    )
                                    if (result.isSuccess) {
                                        savedGateway = VoiceGatewaySettings.get(context)
                                        gatewayBaseUrl = ""
                                        gatewayToken = ""
                                    }
                                    gatewayStatus = result.fold(
                                        { if (isEnglishUi) "Connection successful: " + it else "कनेक्शन सफल: " + it },
                                        { if (isEnglishUi) "Connection failed: " + (it.localizedMessage ?: "Backend request failed") else "कनेक्शन विफल: " + (it.localizedMessage ?: "बैकएंड अनुरोध विफल") }
                                    )
                                    gatewayTesting = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        NovaGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, elevation = 5.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(if (isEnglishUi) "API diagnostic report" else "API डायग्नोस्टिक रिपोर्ट", color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(if (isEnglishUi) "Share a safe report with the support team. It includes provider checks, app/device details, and backend status—API keys and gateway tokens are never included." else "सपोर्ट टीम के साथ सुरक्षित रिपोर्ट साझा करें। इसमें प्रदाता जाँच, ऐप/डिवाइस विवरण और बैकएंड स्थिति शामिल होगी—API keys या gateway tokens कभी शामिल नहीं होंगे।", color = colors.textSecondary, fontSize = 12.sp)
                NovaButton(
                    text = "Generate & Share Diagnostic Report",
                    type = NovaButtonType.SECONDARY,
                    onClick = {
                        diagnosticReport = buildApiDiagnosticReport(context, configured.toMap(), testStatus.toMap())
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, if (isEnglishUi) "Shraddha AI API diagnostic report" else "Shraddha AI API डायग्नोस्टिक रिपोर्ट")
                                putExtra(Intent.EXTRA_TEXT, diagnosticReport)
                            }
                            context.startActivity(Intent.createChooser(send, "Share diagnostic report"))
                        }.onFailure {
                            Toast.makeText(context, if (isEnglishUi) "Report created, but the share sheet could not be opened." else "रिपोर्ट बन गई, लेकिन शेयर विकल्प नहीं खुल सका।", Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (diagnosticReport.isNotBlank()) Text(if (isEnglishUi) "Report created. Review it before sharing." else "रिपोर्ट बन गई। शेयर करने से पहले इसकी समीक्षा करें।", color = colors.success, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(96.dp))
    }
}
