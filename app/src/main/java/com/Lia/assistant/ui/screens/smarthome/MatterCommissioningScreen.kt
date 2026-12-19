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
import androidx.compose.ui.text.style.TextOverflow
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
    var status by remember { mutableStateOf("Connect a Matter device by scanning its QR code or entering its setup code. Google Play services performs secure commissioning.") }

    val commissioningLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        busy = false
        runCatching {
            CommissioningResult.fromIntentSenderResult(result.resultCode, result.data)
        }.onSuccess { completed ->
            val deviceName = completed.deviceName.orEmpty()
            status = if (deviceName.isNotBlank()) {
                "Matter commissioning completed successfully: " + deviceName
            } else {
                "Matter commissioning completed. The device is now in this phone's Android fabric; manage or share it from Android Settings."
            }
            pairingPayload = ""
        }.onFailure { error ->
            status = if (error is ApiException) {
                "Matter commissioning was not completed (Google Play services status " + error.statusCode + "). Check Wi-Fi, Bluetooth and device setup mode before retrying."
            } else {
                "Matter commissioning was cancelled or failed: " + (error.localizedMessage ?: "unknown error")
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
                status = "Enter a Matter QR payload beginning with MT: or an 11/21 digit setup code."
                return
            }
        }
        busy = true
        status = "Preparing secure Matter commissioning…"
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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }, enabled = !busy) { Text("Back") }
            Text(
                "Matter Device Setup",
                modifier = Modifier.weight(1f).padding(top = 8.dp),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("Native QR commissioning • Android fabric", style = MaterialTheme.typography.titleMedium)
        Text("Leave the field empty to open Google's built-in QR scanner, or enter the exact Matter QR text (MT:…) / 11- or 21-digit setup code.")
        OutlinedTextField(
            value = pairingPayload,
            onValueChange = { pairingPayload = it.take(128) },
            label = { Text("Matter QR payload or setup code (optional)") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            singleLine = true
        )
        Button(onClick = { startCommissioning() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Starting commissioning…" else if (pairingPayload.isBlank()) "Scan Matter QR code" else "Commission this Matter device")
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text("Your setup code is used only for this commissioning request and is not saved by Shraddha AI.")
        Text("Requirements: compatible Matter device in pairing mode, Bluetooth/Wi-Fi enabled, and updated Google Play services with Matter modules.")
        Text("This flow commissions the device to the Google fabric. It does not yet expose the device for direct control inside Shraddha AI; Home Assistant discovery remains a separate integration.")
    }
}
