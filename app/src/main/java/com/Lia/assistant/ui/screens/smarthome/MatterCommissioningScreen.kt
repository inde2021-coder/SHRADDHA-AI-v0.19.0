package com.Lia.assistant.ui.screens.smarthome

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.home.matter.Matter
import com.google.android.gms.home.matter.commissioning.CommissioningRequest
import com.google.android.gms.home.matter.commissioning.CommissioningResult
import androidx.compose.foundation.layout.navigationBarsPadding

/** Native Google Home Mobile SDK (play-services-home 16.0.0) commissioning. Pairing payloads are never persisted. */
@Composable
fun MatterCommissioningScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    var pairingPayload by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Add a Matter device by scanning its QR code or entering its setup code. Secure commissioning runs through Google Play services." else "QR कोड स्कैन करके या सेटअप कोड दर्ज करके Matter डिवाइस जोड़ें। सुरक्षित कमीशनिंग Google Play services के माध्यम से होगी।") }

    val commissioningLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        busy = false
        runCatching {
            CommissioningResult.fromIntentSenderResult(result.resultCode, result.data)
        }.onSuccess { completed ->
            val deviceName = completed.deviceName.orEmpty()
            status = if (deviceName.isNotBlank()) {
                (if (isEnglishUi) "Matter device added successfully: " else "Matter डिवाइस सफलतापूर्वक जुड़ गया: ") + deviceName
            } else {
                if (isEnglishUi) "Matter commissioning is complete. The device is now in this phone’s Android fabric; manage or share it from Android Settings." else "Matter कमीशनिंग पूरी हुई। डिवाइस अब इस फ़ोन के Android फ़ैब्रिक में है; इसे Android सेटिंग्स से प्रबंधित या साझा करें।"
            }
            pairingPayload = ""
        }.onFailure { error ->
            status = if (error is ApiException) {
                if (isEnglishUi) "Matter commissioning was not completed (Google Play services status " + error.statusCode + "). Check Wi-Fi, Bluetooth and device setup mode before retrying." else "Matter कमीशनिंग पूरी नहीं हुई (Google Play services स्थिति " + error.statusCode + ")। दोबारा प्रयास करने से पहले Wi-Fi, Bluetooth और डिवाइस का सेटअप मोड जाँचें।"
            } else {
                (if (isEnglishUi) "Matter commissioning was cancelled or failed: " else "Matter कमीशनिंग रद्द हुई या विफल रही: ") + (error.localizedMessage ?: if (isEnglishUi) "Unknown error" else "अज्ञात त्रुटि")
            }
        }
    }

    fun startCommissioning() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            busy = false
            status = if (isEnglishUi) "Native Matter commissioning requires Android 8.1 (API 27) or newer. This device's Android version is below the supported level." else "Native Matter commissioning के लिए Android 8.1 (API 27) या नया संस्करण चाहिए। इस डिवाइस का Android संस्करण समर्थित स्तर से पुराना है।"
            return
        }
        val payload = pairingPayload.trim().takeIf { it.isNotEmpty() }
        if (payload != null) {
            val valid = payload.startsWith("MT:", ignoreCase = true) ||
                payload.matches(Regex("[0-9]{11}|[0-9]{21}"))
            if (!valid || payload.length > 128) {
                status = if (isEnglishUi) "Enter a Matter QR payload starting with MT: or an 11/21-digit setup code." else "MT: से शुरू होने वाला Matter QR payload या 11/21 अंकों का सेटअप कोड दर्ज करें।"
                return
            }
        }
        busy = true
        status = if (isEnglishUi) "Preparing secure Matter commissioning…" else "सुरक्षित Matter कमीशनिंग तैयार हो रही है…"
        val request = runCatching {
            val builder = CommissioningRequest.builder()
            if (payload != null) builder.setOnboardingPayload(payload)
            builder.build()
        }.getOrElse {
            busy = false
            status = (if (isEnglishUi) "Could not create the Matter commissioning request: " else "Matter कमीशनिंग अनुरोध नहीं बन सका: ") + (it.localizedMessage ?: if (isEnglishUi) "invalid setup payload" else "अमान्य सेटअप कोड")
            return
        }
        Matter.getCommissioningClient(context)
            .commissionDevice(request)
            .addOnSuccessListener { sender ->
                runCatching {
                    commissioningLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }.onFailure {
                    busy = false
                    status = (if (isEnglishUi) "Could not open the Google Play services commissioning screen: " else "Google Play services की कमीशनिंग स्क्रीन नहीं खुली: ") + (it.localizedMessage ?: if (isEnglishUi) "unknown error" else "अज्ञात त्रुटि")
                }
            }
            .addOnFailureListener { error ->
                busy = false
                status = (if (isEnglishUi) "Google Matter service unavailable or commissioning failed: " else "Google Matter सेवा उपलब्ध नहीं है या कमीशनिंग विफल हुई: ") + (error.localizedMessage ?: error.javaClass.simpleName)
            }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }, enabled = !busy) { Text(if (isEnglishUi) "Back" else "वापस") }
            Text(if (isEnglishUi) "Matter device setup" else "Matter डिवाइस सेटअप", modifier = Modifier.weight(1f).padding(top = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2)
        }
        Text(if (isEnglishUi) "Native QR commissioning • Android fabric" else "नेटिव QR कमीशनिंग • Android फ़ैब्रिक", style = MaterialTheme.typography.titleMedium)
        Text(if (isEnglishUi) "Leave the field empty to open Google’s QR scanner, or enter Matter QR text (MT:…) / an 11- or 21-digit setup code." else "Google का QR स्कैनर खोलने के लिए फ़ील्ड खाली छोड़ें, या Matter QR टेक्स्ट (MT:…) / 11 या 21 अंकों का सेटअप कोड दर्ज करें।")
        OutlinedTextField(
            value = pairingPayload,
            onValueChange = { pairingPayload = it.take(128) },
            label = { Text(if (isEnglishUi) "Matter QR payload or setup code (optional)" else "Matter QR payload या सेटअप कोड (वैकल्पिक)") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true
        )
        Button(onClick = { startCommissioning() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (isEnglishUi) { if (busy) "Starting commissioning…" else if (pairingPayload.isBlank()) "Scan Matter QR code" else "Commission this Matter device" } else { if (busy) "कमीशनिंग शुरू हो रही है…" else if (pairingPayload.isBlank()) "Matter QR कोड स्कैन करें" else "इस Matter डिवाइस को कमीशन करें" })
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text(if (isEnglishUi) "Your setup code is used only for this commissioning request. Shraddha AI does not save it." else "आपका सेटअप कोड केवल इसी कमीशनिंग अनुरोध में उपयोग होगा। Shraddha AI इसे सेव नहीं करता।")
        Text(if (isEnglishUi) "Requirements: a compatible Matter device in pairing mode, Bluetooth/Wi-Fi enabled, and updated Google Play services with the Matter module." else "आवश्यकताएँ: पेयरिंग मोड में संगत Matter डिवाइस, Bluetooth/Wi-Fi चालू और Matter मॉड्यूल सहित अपडेटेड Google Play services।")
        Text(if (isEnglishUi) "This process adds the device to the Google fabric. It cannot yet be controlled directly inside Shraddha AI; adding it to Home Assistant is a separate step." else "यह प्रक्रिया डिवाइस को Google फ़ैब्रिक से जोड़ती है। अभी Shraddha AI के भीतर इसे सीधे नियंत्रित नहीं किया जा सकता; Home Assistant में जोड़ना अलग चरण है।")
    }
}
