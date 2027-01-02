package com.Lia.assistant.ui.screens.privacy

import androidx.compose.material.icons.automirrored.filled.ArrowBack
import android.content.Intent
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.VoiceForegroundService
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.future.LocalAuditTrail
import `in`.shraddha.ai.link.DeviceLinkManager
import `in`.shraddha.ai.screen.ScreenShareService
import `in`.shraddha.ai.vision.LiveEyesCameraService
import `in`.shraddha.ai.vision.RemoteCameraService
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun PrivacyScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    var showStopConfirmation by remember { mutableStateOf(false) }
    var actionStatus by remember { mutableStateOf("") }

    fun stopAllLocalSessions() {
        VoiceSessionManager.stop()
        context.stopService(Intent(context, VoiceForegroundService::class.java))
        context.stopService(Intent(context, LiveEyesCameraService::class.java))
        context.stopService(Intent(context, RemoteCameraService::class.java))
        context.stopService(Intent(context, ScreenShareService::class.java))
        DeviceLinkManager.disconnect()
        LocalAuditTrail(context).append(
            "emergency_stop",
            "completed",
            "Stopped local voice, live camera, remote camera, screen-share services and disconnected the device relay."
        )
        actionStatus = if (isEnglishUi) "Request to stop local voice, camera, screen-share and device relay sessions completed. Paired-device records were not revoked; revoke them separately in Device Center." else "स्थानीय voice, camera, screen-share और device relay sessions रोकने का अनुरोध पूरा हुआ। Paired device records revoke नहीं हुए; उन्हें Device Center में अलग से revoke करें।"
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky().navigationBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NovaTopBar(title = if (isEnglishUi) "Privacy & Security" else "गोपनीयता और सुरक्षा", navigationIcon = {
            androidx.compose.material3.IconButton(onClick = { navController.popBackStack() }) {
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (isEnglishUi) "Back" else "वापस",
                    tint = colors.textPrimary
                )
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Local memory and API keys" else "स्थानीय मेमोरी और API keys",  color = colors.accent, fontSize = 16.sp)
                Text(
                    if (isEnglishUi) "Conversation memory may be stored locally in the app's encrypted storage. Optional cloud memory sync requires a configured Firebase project, account/rules setup, and your permission. The Gemini key is encrypted with Android Keystore AES-GCM; key storage for other providers must be assessed separately. API keys, biometric templates, and pairing secrets are not included in ordinary backups." else "बातचीत की मेमोरी ऐप के एन्क्रिप्टेड स्टोरेज में स्थानीय रूप से रखी जा सकती है। वैकल्पिक क्लाउड मेमोरी सिंक के लिए कॉन्फ़िगर किया गया Firebase प्रोजेक्ट, अकाउंट/रूल्स सेटअप और आपकी अनुमति आवश्यक है। Gemini key, Android Keystore AES-GCM से एन्क्रिप्ट होती है; अन्य प्रदाताओं की key storage अलग से जाँची जानी चाहिए। API keys, बायोमेट्रिक टेम्पलेट और pairing secrets सामान्य बैकअप में शामिल नहीं होते।",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Voice, camera and screen data" else "आवाज़, कैमरा और स्क्रीन डेटा",  color = colors.accent, fontSize = 16.sp)
                Text(
                    if (isEnglishUi) "Voice audio is sent to the provider/backend selected for the active voice mode using its supported secure connection. Visual Lens sends selected camera frames to the configured HTTPS AI backend only while its foreground service is running. Accessibility actions run on the device, but when you request screen/visual sharing, encrypted frames may be sent to a verified paired device. Android permission indicators and foreground notifications appear while capture services are running." else "आवाज़ का ऑडियो सक्रिय voice mode के लिए चुने गए प्रदाता/बैकएंड को उसके समर्थित सुरक्षित कनेक्शन से भेजा जाता है। Visual Lens, foreground service चालू रहने पर ही चुने गए कैमरा फ़्रेम कॉन्फ़िगर किए HTTPS AI बैकएंड को भेजता है। Accessibility actions डिवाइस पर चलते हैं, लेकिन आपके अनुरोध पर स्क्रीन/दृश्य साझा करने से एन्क्रिप्टेड फ़्रेम सत्यापित paired device को भेजे जा सकते हैं। कैप्चर सेवाएँ चलने के दौरान Android अनुमति संकेतक और foreground notifications दिखाई देते हैं।",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Device pairing and file transfer" else "डिवाइस पेयरिंग और फ़ाइल ट्रांसफ़र",  color = colors.accent, fontSize = 16.sp)
                Text(
                    if (isEnglishUi) "After fingerprint verification, visual frames, clipboard text, Quick Share attachments, and large-file chunks exchanged with a paired device use ECDH-derived AES-GCM encryption. The relay enforces scoped and one-time permissions but cannot read encrypted attachment contents. Remote actions require permission from the target device. File-transfer chunk indexes, byte sizes, and SHA-256 are checked before saving; the current Android transfer limit is 100 MiB. Malware scanning and interrupted transfers across multiple real devices have not yet been verified. Disconnecting this phone does not delete files saved on another device." else "फिंगरप्रिंट सत्यापन के बाद जुड़े डिवाइस के दृश्य फ़्रेम, क्लिपबोर्ड टेक्स्ट, क्विक-शेयर अटैचमेंट और बड़ी फ़ाइलों के हिस्से ECDH से बनी AES-GCM एन्क्रिप्शन का उपयोग करते हैं। रिले श्रेणी की अनुमतियाँ और एक बार की अनुमति लागू करता है, लेकिन एन्क्रिप्टेड अटैचमेंट की सामग्री नहीं पढ़ सकता। रिमोट एक्शन के लिए लक्ष्य डिवाइस की अनुमति आवश्यक है। सेव करने से पहले फ़ाइल ट्रांसफ़र में हिस्सों के क्रमांक, बाइट आकार और SHA-256 जाँचे जाते हैं; Android पर वर्तमान ट्रांसफ़र सीमा 100 MiB है। मैलवेयर स्कैनिंग और कई वास्तविक डिवाइसों पर बाधित ट्रांसफ़र की जाँच अभी सत्यापित नहीं है। इस फ़ोन को डिस्कनेक्ट करने से दूसरे डिवाइस की सेव फ़ाइलें नहीं मिटतीं।",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Audit and user controls" else "ऑडिट और उपयोगकर्ता नियंत्रण",  color = colors.accent, fontSize = 16.sp)
                Text(
                    if (isEnglishUi) "The local audit trail stores encrypted event metadata and does not store passwords, API tokens, raw biometrics, screen frames, or message contents. Stop capture below and disconnect this device's relay session. To permanently remove a paired device, use the owner-authorized revoke option in Device Center." else "स्थानीय audit trail एन्क्रिप्टेड event metadata रखती है और इसमें passwords, API tokens, raw biometrics, screen frames या संदेशों की सामग्री सेव नहीं की जाती। नीचे से capture रोकें और इस डिवाइस का relay session disconnect करें। किसी paired device को स्थायी रूप से हटाने के लिए Device Center का owner-authorized revoke विकल्प उपयोग करें।",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 22.sp
                )
                NovaButton(
                    text = if (isEnglishUi) "Stop all local live sessions" else "सभी स्थानीय लाइव सेशन रोकें",
                    onClick = { showStopConfirmation = true },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                if (actionStatus.isNotBlank()) Text(actionStatus, color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
    }

    if (showStopConfirmation) {
        AlertDialog(
            onDismissRequest = { showStopConfirmation = false },
            title = { Text(if (isEnglishUi) "Stop all live sessions?" else "सभी लाइव सेशन रोकें?") },
            text = { Text(if (isEnglishUi) "Voice, live camera, remote camera, screen sharing, and this phone's device relay will stop. This will not delete paired-device records or revoke permissions on another device." else "आवाज़, लाइव कैमरा, रिमोट कैमरा, स्क्रीन शेयरिंग और इस फोन का device relay बंद हो जाएगा। इससे paired-device रिकॉर्ड नहीं मिटेंगे और न ही दूसरे डिवाइस की अनुमति रद्द होगी।") },
            confirmButton = {
                TextButton(onClick = {
                    stopAllLocalSessions()
                    showStopConfirmation = false
                }) { Text(if (isEnglishUi) "Stop all" else "सभी रोकें") }
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirmation = false }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") }
            }
        )
    }
}
