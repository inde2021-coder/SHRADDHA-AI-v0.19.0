package com.Lia.assistant.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.Lia.assistant.data.ApiKeyVaultMigration
import com.Lia.assistant.data.PasswordProtectedApiKeyVault
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ApiKeyVaultPanel(context: Context, onAccessChanged: (Boolean) -> Unit) {
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(PasswordProtectedApiKeyVault.isConfigured(context)) }
    var unlocked by remember { mutableStateOf(PasswordProtectedApiKeyVault.isUnlocked()) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var showResetConfirm by remember { mutableStateOf(false) }

    NovaGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, elevation = 5.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("पासवर्ड-सुरक्षित API कुंजी वॉल्ट", color = colors.textPrimary)
            Text(
                "प्रदाता कुंजियाँ AES-256-GCM से एन्क्रिप्ट होती हैं। पासवर्ड से बनी कुंजी तब तक मेमोरी में रहती है जब तक आप वॉल्ट लॉक नहीं करते या ऐप प्रक्रिया समाप्त नहीं होती। बैकएंड मोड इससे अलग रहता है।",
                color = colors.textSecondary
            )
            if (!configured) {
                Text("मौजूदा एन्क्रिप्टेड प्रदाता कुंजियों को सुरक्षित वॉल्ट में ले जाने के लिए पासवर्ड बनाएँ।", color = colors.textSecondary)
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("नया वॉल्ट पासवर्ड (कम-से-कम 10 अक्षर)") },
                    visualTransformation = PasswordVisualTransformation()
                )
                OutlinedTextField(
                    value = confirm, onValueChange = { confirm = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("वॉल्ट पासवर्ड की पुष्टि करें") },
                    visualTransformation = PasswordVisualTransformation()
                )
                NovaButton(
                    text = if (busy) "सुरक्षा चालू हो रही है…" else "पासवर्ड सुरक्षा चालू करें",
                    enabled = !busy && password.isNotBlank() && confirm.isNotBlank(),
                    onClick = {
                        if (password != confirm) {
                            message = "दोनों पासवर्ड मेल नहीं खाते।"
                        } else {
                            busy = true
                            val secret = password.toCharArray()
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { ApiKeyVaultMigration.enable(context, secret) }
                                }
                                secret.fill('\u0000')
                                busy = false
                                result.onSuccess {
                                    configured = true
                                    unlocked = true
                                    password = ""
                                    confirm = ""
                                    message = "पासवर्ड सुरक्षा चालू हो गई। मौजूदा प्रदाता कुंजियाँ सुरक्षित वॉल्ट में स्थानांतरित हो गईं।"
                                    onAccessChanged(true)
                                }.onFailure {
                                    message = it.message ?: "पासवर्ड सुरक्षा चालू नहीं हो सकी।"
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (!unlocked) {
                Text("वॉल्ट लॉक है। प्रदाता कुंजियाँ देखने, जाँचने, जोड़ने या हटाने के लिए इसे अनलॉक करें।", color = colors.textSecondary)
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("वॉल्ट पासवर्ड") },
                    visualTransformation = PasswordVisualTransformation()
                )
                NovaButton(
                    text = if (busy) "अनलॉक हो रहा है…" else "वॉल्ट अनलॉक करें",
                    enabled = !busy && password.isNotBlank(),
                    onClick = {
                        busy = true
                        val secret = password.toCharArray()
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { PasswordProtectedApiKeyVault.unlock(context, secret) }
                            }
                            secret.fill('\u0000')
                            busy = false
                            password = ""
                            unlocked = result.getOrDefault(false)
                            message = if (unlocked) "Vault unlocked." else "पासवर्ड गलत है या वॉल्ट डेटा क्षतिग्रस्त है।"
                            onAccessChanged(unlocked)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                NovaButton(
                    text = "पासवर्ड भूल गए? वॉल्ट रीसेट करें",
                    type = NovaButtonType.SECONDARY,
                    onClick = { showResetConfirm = true },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text("वॉल्ट इस सक्रिय ऐप सेशन के लिए अनलॉक है।", color = colors.success)
                NovaButton(
                    text = "अभी वॉल्ट लॉक करें",
                    type = NovaButtonType.SECONDARY,
                    onClick = {
                        PasswordProtectedApiKeyVault.lock()
                        unlocked = false
                        onAccessChanged(false)
                        message = "वॉल्ट लॉक हो गया।"
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("वॉल्ट पासवर्ड बदलें", color = colors.textPrimary)
                OutlinedTextField(
                    value = currentPassword, onValueChange = { currentPassword = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("मौजूदा पासवर्ड") },
                    visualTransformation = PasswordVisualTransformation()
                )
                OutlinedTextField(
                    value = newPassword, onValueChange = { newPassword = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("नया पासवर्ड (कम-से-कम 10 अक्षर)") },
                    visualTransformation = PasswordVisualTransformation()
                )
                OutlinedTextField(
                    value = confirmNewPassword, onValueChange = { confirmNewPassword = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("नए पासवर्ड की पुष्टि करें") },
                    visualTransformation = PasswordVisualTransformation()
                )
                NovaButton(
                    text = if (busy) "अपडेट हो रहा है…" else "पासवर्ड बदलें",
                    type = NovaButtonType.SECONDARY,
                    enabled = !busy && currentPassword.isNotBlank() && newPassword.isNotBlank() && confirmNewPassword.isNotBlank(),
                    onClick = {
                        if (newPassword != confirmNewPassword) {
                            message = "नए पासवर्ड मेल नहीं खाते।"
                        } else {
                            busy = true
                            val oldSecret = currentPassword.toCharArray()
                            val newSecret = newPassword.toCharArray()
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { PasswordProtectedApiKeyVault.changePassword(context, oldSecret, newSecret) }
                                }
                                oldSecret.fill('\u0000')
                                newSecret.fill('\u0000')
                                busy = false
                                currentPassword = ""
                                newPassword = ""
                                confirmNewPassword = ""
                                message = result.fold(
                                    { "वॉल्ट पासवर्ड बदल गया। सेव की गई API कुंजियाँ दोबारा एन्क्रिप्ट हुईं।" },
                                    { it.message ?: "पासवर्ड नहीं बदला जा सका।" }
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (message.isNotBlank()) Text(message, color = if (message.contains("नहीं") || message.contains("विफल") || message.contains("गलत") || message.contains("क्षतिग्रस्त") || message.contains("not") || message.contains("Incorrect") || message.contains("Could not")) colors.error else colors.textSecondary)
            Text(
                "महत्वपूर्ण: पासवर्ड भूलने पर सुरक्षित कुंजियाँ वापस नहीं मिल सकतीं। रीसेट तभी करें जब आप कुंजियों को स्थायी रूप से हटाने के लिए तैयार हों।",
                color = colors.textSecondary
            )
        }
    }
    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("API कुंजियाँ हमेशा के लिए हटाएँ?") },
            text = { Text("वॉल्ट पासवर्ड वापस नहीं पाया जा सकता। रीसेट करने से इस फ़ोन में सेव Gemini, OpenAI, Groq, Claude और Perplexity की सभी कुंजियाँ हट जाएँगी। आपको उन्हें फिर से दर्ज करना होगा। इससे बैकएंड मोड नहीं बदलेगा।") },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    val result = runCatching { ApiKeyVaultMigration.resetAndDeleteAll(context) }
                    result.onSuccess {
                        configured = false
                        unlocked = false
                        password = ""
                        message = "वॉल्ट रीसेट हो गया। सभी सेव API कुंजियाँ हट गईं; उन्हें दोबारा जोड़ें।"
                        onAccessChanged(false)
                    }.onFailure {
                        message = it.message ?: "वॉल्ट रीसेट नहीं हो सका।"
                    }
                }) { Text("कुंजियाँ हटाएँ और रीसेट करें") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("रद्द करें") }
            }
        )
    }
}
