package com.Lia.assistant.ui.screens.smarthome

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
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

/** Native Google Home Mobile SDK (play-services-home 16.0.0) commissioning. Pairing payloads are never persisted. */
@Composable
fun MatterCommissioningScreen(navController: NavController) {
    val context = LocalContext.current
    var pairingPayload by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("QR कोड स्कैन करके या सेटअप कोड दर्ज करके Matter डिवाइस जोड़ें। सुरक्षित कमीशनिंग Google Play services के माध्यम से होगी।") }

    val commissioningLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        busy = false
        runCatching {
            CommissioningResult.fromIntentSenderResult(result.resultCode, result.data)
        }.onSuccess { completed ->
            val deviceName = completed.deviceName.orEmpty()
            status = if (deviceName.isNotBlank()) {
                "Matter डिवाइस सफलतापूर्वक जुड़ गया: " + deviceName
            } else {
                "Matter कमीशनिंग पूरी हुई। डिवाइस अब इस फ़ोन के Android फ़ैब्रिक में है; इसे Android सेटिंग्स से प्रबंधित या साझा करें।"
            }
            pairingPayload = ""
        }.onFailure { error ->
            status = if (error is ApiException) {
                "Matter commissioning was not completed (Google Play services status " + error.statusCode + "). Check Wi-Fi, Bluetooth and device setup mode before retrying."
            } else {
                "Matter कमीशनिंग रद्द हुई या विफल रही: " + (error.localizedMessage ?: "अज्ञात त्रुटि")
            }
        }
    }

    fun startCommissioning() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            busy = false
            status = "Native Matter commissioning requires Android 8.1 (API 27) or newer. This device's Android version is below the supported level."
            return
        }
        val payload = pairingPayload.trim().takeIf { it.isNotEmpty() }
        if (payload != null) {
            val valid = payload.startsWith("MT:", ignoreCase = true) ||
                payload.matches(Regex("[0-9]{11}|[0-9]{21}"))
            if (!valid || payload.length > 128) {
                status = "MT: से शुरू होने वाला Matter QR payload या 11/21 अंकों का सेटअप कोड दर्ज करें।"
                return
            }
        }
        busy = true
        status = "सुरक्षित Matter कमीशनिंग तैयार हो रही है…"
        val request = runCatching {
            val builder = CommissioningRequest.builder()
            if (payload != null) builder.setOnboardingPayload(payload)
            builder.build()
        }.getOrElse {
            busy = false
            status = "Could not create the Matter commissioning request: " + (it.localizedMessage ?: "invalid setup payload")
            return
        }
        Matter.getCommissioningClient(context)
            .commissionDevice(request)
            .addOnSuccessListener { sender ->
                runCatching {
                    commissioningLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }.onFailure {
                    busy = false
                    status = "Could not open the Google Play services commissioning screen: " + (it.localizedMessage ?: "unknown error")
                }
            }
            .addOnFailureListener { error ->
                busy = false
                status = "Google Matter service unavailable or commissioning failed: " + (error.localizedMessage ?: error.javaClass.simpleName)
            }
    }

    Column(
        Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }, enabled = !busy) { Text("वापस") }
            Text("Matter डिवाइस सेटअप", modifier = Modifier.weight(1f).padding(top = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2)
        }
        Text("नेटिव QR कमीशनिंग • Android फ़ैब्रिक", style = MaterialTheme.typography.titleMedium)
        Text("Google का QR स्कैनर खोलने के लिए फ़ील्ड खाली छोड़ें, या Matter QR टेक्स्ट (MT:…) / 11 या 21 अंकों का सेटअप कोड दर्ज करें।")
        OutlinedTextField(
            value = pairingPayload,
            onValueChange = { pairingPayload = it.take(128) },
            label = { Text("Matter QR payload या सेटअप कोड (वैकल्पिक)") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true
        )
        Button(onClick = { startCommissioning() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "कमीशनिंग शुरू हो रही है…" else if (pairingPayload.isBlank()) "Matter QR कोड स्कैन करें" else "इस Matter डिवाइस को कमीशन करें")
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text("आपका सेटअप कोड केवल इसी कमीशनिंग अनुरोध में उपयोग होगा। Shraddha AI इसे सेव नहीं करता।")
        Text("आवश्यकताएँ: पेयरिंग मोड में संगत Matter डिवाइस, Bluetooth/Wi-Fi चालू और Matter मॉड्यूल सहित अपडेटेड Google Play services।")
        Text("यह प्रक्रिया डिवाइस को Google फ़ैब्रिक से जोड़ती है। अभी Shraddha AI के भीतर इसे सीधे नियंत्रित नहीं किया जा सकता; Home Assistant में जोड़ना अलग चरण है।")
    }
}
