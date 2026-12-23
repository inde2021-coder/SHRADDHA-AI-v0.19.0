package com.Lia.assistant.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import `in`.shraddha.ai.link.DeviceLinkManager
import org.json.JSONObject
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.IndicConformerRuntime
import com.Lia.assistant.voice.OfflineShraddhaVoiceRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import `in`.shraddha.ai.biometric.BiometricModelInstaller

/**
 * Single entry point for model, voice and official-resource libraries.
 * The specialized screens remain the owners of import/download/runtime actions.
 */
@Composable
fun LibraryScreen(navController: NavController) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var asrStatuses by remember { mutableStateOf<Map<IndicConformerRuntime.Language, IndicConformerRuntime.Status>>(emptyMap()) }
    var asrCatalogue by remember { mutableStateOf<List<IndicConformerRuntime.PackInfo>>(emptyList()) }
    var voiceStatuses by remember { mutableStateOf<Map<OfflineShraddhaVoiceRuntime.Language, OfflineShraddhaVoiceRuntime.Status>>(emptyMap()) }
    var modelImportStatus by remember { mutableStateOf("स्थिति जाँची जा रही है…") }
    var biometricStatuses by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var libraryRefreshKey by remember { mutableStateOf(0) }
    var pendingBiometricRemoval by remember { mutableStateOf<String?>(null) }
    var biometricActionStatus by remember { mutableStateOf("") }
    var pcLibraryStatus by remember { mutableStateOf<JSONObject?>(null) }
    var pcLibraryStatusMessage by remember { mutableStateOf("") }
    var pcLibraryPendingPeer by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val listener: (JSONObject) -> Unit = { response ->
            scope.launch {
                if (response.optString("fromDeviceId") == pcLibraryPendingPeer) {
                    pcLibraryStatus = response
                    pcLibraryPendingPeer = null
                    pcLibraryStatusMessage = if (response.optBoolean("ok")) {
                        "PC की verified Library स्थिति प्राप्त हुई।"
                    } else {
                        response.optString("error", "PC ने Library स्थिति साझा नहीं की।")
                    }
                }
            }
        }
        DeviceLinkManager.onLibraryStatusResponse = listener
        onDispose {
            if (DeviceLinkManager.onLibraryStatusResponse === listener) {
                DeviceLinkManager.onLibraryStatusResponse = null
            }
        }
    }

    val trustedPcPeers = DeviceLinkManager.pairedDevices().filter { peer ->
        peer.online && !peer.platform.contains("android", ignoreCase = true) &&
            DeviceLinkManager.isE2ETrusted(peer.id)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) libraryRefreshKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(context, libraryRefreshKey) {
        val asr = withContext(Dispatchers.IO) {
            IndicConformerRuntime.Language.entries.associateWith { language ->
                IndicConformerRuntime.status(context.applicationContext, language)
            }
        }
        val voices = withContext(Dispatchers.IO) {
            OfflineShraddhaVoiceRuntime.Language.entries.associateWith { language ->
                OfflineShraddhaVoiceRuntime.status(context.applicationContext, language)
            }
        }
        val (llmStatus, biometrics) = withContext(Dispatchers.IO) {
            val importedPath = context.getSharedPreferences("shraddha_offline_model", android.content.Context.MODE_PRIVATE)
                .getString("active_model_path", "").orEmpty()
            val llmDirectory = File(context.filesDir, "offline-models").canonicalFile
            val candidateLlmFile = importedPath.takeIf { it.isNotBlank() }?.let(::File)
            val llmFile = candidateLlmFile?.takeIf { candidate ->
                !Files.isSymbolicLink(candidate.toPath()) &&
                    runCatching { candidate.canonicalFile.parentFile == llmDirectory && candidate.name == "active.litertlm" }
                        .getOrDefault(false)
            }
            val localLlmStatus = when {
                importedPath.isBlank() -> "कोई LiteRT-LM मॉडल इम्पोर्ट नहीं है।"
                llmFile == null -> "Saved LiteRT-LM path app-private offline-models folder से बाहर है; इसे load नहीं किया जाएगा।"
                !llmFile.isFile -> "Saved LiteRT-LM file इस डिवाइस पर नहीं मिली।"
                else -> {
                    val sizeMb = llmFile.length() / (1024.0 * 1024.0)
                    "इम्पोर्टेड ${llmFile.name} • %.1f MB • publisher digest/license metadata उपलब्ध नहीं; runtime/RAM preflight अलग से चलाएँ।"
                        .format(java.util.Locale.ROOT, sizeMb)
                }
            }
            val biometricStatus = BiometricModelInstaller.supportedModels().associate { spec ->
                val file = File(context.filesDir, "biometric-models/${spec.fileName}")
                val verified = !Files.isSymbolicLink(file.toPath()) && file.isFile &&
                    (spec.expectedBytes == null || file.length() == spec.expectedBytes) &&
                    runCatching { sha256ForLibrary(file).equals(spec.sha256, ignoreCase = true) }.getOrDefault(false)
                spec.kind to if (verified) {
                    "SHA-256 verified • ${file.length()} bytes"
                } else if (file.exists()) {
                    "Present but integrity check failed — blocked"
                } else {
                    "Not installed"
                }
            }
            localLlmStatus to biometricStatus
        }
        asrStatuses = asr
        asrCatalogue = IndicConformerRuntime.catalogue()
        voiceStatuses = voices
        biometricStatuses = biometrics
        modelImportStatus = llmStatus
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "श्रद्धा AI लाइब्रेरी", actions = {
            IconButton(onClick = { libraryRefreshKey++ }) {
                Icon(Icons.Default.Refresh, contentDescription = "स्थिति ताज़ा करें", tint = colors.accent)
            }
        }, navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("मॉडल और वॉइस लाइब्रेरी", color = colors.accent)
                Text(
                    "यहाँ से ऑन-डिवाइस AI मॉडल, भाषा पहचान, Shraddha voice packs और आधिकारिक लाइब्रेरी प्रबंधित करें। डाउनलोड/इम्पोर्ट संबंधित स्क्रीन पर स्पष्ट user action से ही होगा।",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("वास्तविक इंस्टॉल स्थिति", color = colors.accent)
                if (asrStatuses.isEmpty() || voiceStatuses.isEmpty()) {
                    Text("Installed model और voice pack status जाँचे जा रहे हैं…", color = colors.textSecondary, fontSize = 12.sp)
                } else {
                    asrStatuses.values.forEach { status ->
                        Text("ASR • ${status.language.label}: ${status.availability} — ${status.detail}", color = colors.textSecondary, fontSize = 11.sp)
                    }
                    asrCatalogue.forEach { pack ->
                        Text(
                            "ASR provenance • ${pack.language.label}: ${pack.license ?: "license not declared"} • ${pack.modelUrl.substringAfter("://").substringBefore("/")} • model SHA-256 ${pack.modelSha256.take(12)}… • tokens SHA-256 ${pack.tokensSha256.take(12)}…",
                            color = colors.textSecondary,
                            fontSize = 10.sp
                        )
                    }
                    voiceStatuses.forEach { (language, status) ->
                        Text("TTS • ${language.name}: ${if (status.ready) "READY" else "NOT INSTALLED"} — ${status.detail}", color = colors.textSecondary, fontSize = 11.sp)
                        if (status.ready) {
                            Text(
                                "TTS provenance • license: ${status.license ?: "not declared"} • version: ${status.version ?: "not declared"} • source: ${status.source ?: "not declared"}",
                                color = colors.textSecondary,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
                Text("Offline LLM • $modelImportStatus", color = colors.textSecondary, fontSize = 11.sp)
                biometricStatuses.forEach { (kind, status) ->
                    Text("Biometric • $kind: $status", color = colors.textSecondary, fontSize = 11.sp)
                    if (status != "Not installed") {
                        NovaButton(
                            text = "Remove $kind model",
                            onClick = { pendingBiometricRemoval = kind },
                            modifier = Modifier.fillMaxWidth(),
                            type = NovaButtonType.TEXT
                        )
                    }
                }
                if (biometricActionStatus.isNotBlank()) {
                    Text(biometricActionStatus, color = colors.textSecondary, fontSize = 11.sp)
                }
            }
        }

        LibraryEntry(
            title = "ऑफ़लाइन भाषा पहचान (ASR)",
            detail = "Hindi, English, Marathi और Sanskrit के checksum-pinned offline ASR packs। English के लिए NVIDIA NeMo Conformer-CTC small (CC BY 4.0 attribution सहित) उपलब्ध है। Download, verification और microphone controls Voice स्क्रीन में हैं। Pawari अभी community data और native-speaker validation के बिना उपलब्ध नहीं है.",
            action = "ASR मॉडल खोलें",
            onClick = { navController.navigate("voice") }
        )

        LibraryEntry(
            title = "Shraddha Voice Packs (TTS)",
            detail = "Hindi, English, Marathi और Sanskrit के स्थानीय Piper/VITS voice packs इम्पोर्ट और preview करें। प्रत्येक भाषा की वास्तविक उपलब्धता installed pack और उसके manifest verification पर निर्भर है।",
            action = "Voice Library खोलें",
            onClick = { navController.navigate("voice") },
            secondaryAction = "लाइसेंस और स्रोत देखें",
            onSecondaryClick = { navController.navigate("plugins") }
        )

        LibraryEntry(
            title = "ऑफ़लाइन AI / LLM मॉडल",
            detail = "संगत LiteRT-LM .litertlm फ़ाइल इम्पोर्ट करें, device RAM/storage की शुरुआती जाँच करें और लोकल inference चलाएँ। मॉडल फ़ाइल APK में bundled नहीं है।",
            action = "ऑफ़लाइन AI मॉडल खोलें",
            onClick = { navController.navigate("offline_model") }
        )

        LibraryEntry(
            title = "बायोमेट्रिक मॉडल",
            detail = "Face, speaker-similarity और anti-spoofing ONNX मॉडल केवल संबंधित biometric सुविधा के समय user action से install होते हैं। ये identity का पक्का प्रमाण या अकेला authentication factor नहीं हैं।",
            action = "People Memory / Biometric सुविधा खोलें",
            onClick = { navController.navigate("people_memory") },
            secondaryAction = "मॉडल लाइसेंस और सीमाएँ देखें",
            onSecondaryClick = { navController.navigate("plugins") }
        )

        LibraryEntry(
            title = "आधिकारिक लाइब्रेरी और प्लगइन स्रोत",
            detail = "Publisher की official documentation/release pages, allowlisted downloads और download history। बाहरी APK, JAR, DEX या script अपने-आप install/execute नहीं होते।",
            action = "आधिकारिक लाइब्रेरी खोलें",
            onClick = { navController.navigate("plugins") }
        )

        LibraryEntry(
            title = "ऑफ़लाइन अनुवाद मॉडल",
            detail = "English built-in pivot है; Hindi और Marathi के ML Kit मॉडल user द्वारा डाउनलोड किए जा सकते हैं। यह सुविधा Sanskrit या Pawari translation support का दावा नहीं करती।",
            action = "अनुवाद मॉडल खोलें",
            onClick = { navController.navigate("offline_translation") }
        )

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Android ↔ PC Library स्थिति", color = colors.accent)
                Text(
                    "Verified paired PC से केवल read-only model-pack summary माँगी जा सकती है। PC पर अनुमति देने के बाद नाम, task, भाषा, version और integrity status आएँगे। कोई file path, model binary या निजी file content साझा नहीं होगा।",
                    color = colors.textSecondary,
                    fontSize = 11.sp
                )
                if (trustedPcPeers.isEmpty()) {
                    Text("अभी कोई online, mutually verified PC companion उपलब्ध नहीं है। पहले Device Link में दोनों तरफ fingerprint verify करें।", color = colors.textSecondary, fontSize = 11.sp)
                } else {
                    trustedPcPeers.forEach { peer ->
                        Text("${peer.name} • ${peer.platform}", color = colors.textPrimary, fontSize = 12.sp)
                        NovaButton(
                            text = "इस PC की Library स्थिति माँगें",
                            onClick = {
                                pcLibraryStatus = null
                                pcLibraryPendingPeer = peer.id
                                val requestId = DeviceLinkManager.requestPcLibraryStatus(peer.id)
                                pcLibraryStatusMessage = if (requestId != null) {
                                    "अनुरोध सुरक्षित रूप से भेजा गया। PC पर अनुमति की प्रतीक्षा है।"
                                } else {
                                    pcLibraryPendingPeer = null
                                    "अनुरोध नहीं भेजा जा सका। PC की pairing और connection जाँचें।"
                                }
                                if (requestId != null) scope.launch {
                                    delay(120_000)
                                    if (pcLibraryPendingPeer == peer.id) {
                                        pcLibraryPendingPeer = null
                                        pcLibraryStatusMessage = "PC से जवाब नहीं मिला। Connection जाँचकर फिर अनुरोध करें।"
                                    }
                                }
                            },
                            enabled = pcLibraryPendingPeer == null,
                            modifier = Modifier.fillMaxWidth(),
                            type = NovaButtonType.SECONDARY
                        )
                    }
                }
                if (pcLibraryStatusMessage.isNotBlank()) {
                    Text(pcLibraryStatusMessage, color = colors.textSecondary, fontSize = 11.sp)
                }
                pcLibraryStatus?.takeIf { it.optBoolean("ok") }?.let { snapshot ->
                    Text(
                        "PC पर ${snapshot.optInt("totalInstalled")} pack(s) • ${if (snapshot.optBoolean("truncated")) "सूची सीमित है" else "पूरी सूची"}",
                        color = colors.textPrimary,
                        fontSize = 12.sp
                    )
                    snapshot.optJSONArray("packs")?.let { packs ->
                        for (index in 0 until packs.length()) {
                            val pack = packs.optJSONObject(index) ?: continue
                            Text(
                                "${pack.optString("name")} • ${pack.optString("task")} • ${pack.optString("language")} • ${pack.optString("version")} • ${if (pack.optBoolean("verified")) "Verified" else "Integrity failed"}",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        Text(
            "सुरक्षा: किसी मॉडल को तभी Ready माना जाएगा जब संबंधित runtime उसकी integrity और आवश्यक files सत्यापित करे। केवल catalog में नाम दिखना installation या quality validation का प्रमाण नहीं है।",
            color = colors.textSecondary,
            fontSize = 11.sp
        )
    }
    pendingBiometricRemoval?.let { kind ->
        AlertDialog(
            onDismissRequest = { pendingBiometricRemoval = null },
            title = { Text("$kind biometric model हटाएँ?") },
            text = { Text("इससे चुना हुआ ONNX model और उसके temporary download files इस डिवाइस से हटेंगे। यदि biometric capture चालू है तो पहले उसे बंद करें।") },
            confirmButton = {
                NovaButton(text = "हटाएँ", onClick = {
                    pendingBiometricRemoval = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { BiometricModelInstaller.removeInstalled(context, kind, confirmed = true) }
                        }
                        biometricActionStatus = result.fold(
                            { if (it) "$kind model इस डिवाइस से हटा दिया गया।" else "$kind model पहले से installed नहीं है।" },
                            { it.localizedMessage ?: "$kind model नहीं हटाया जा सका।" }
                        )
                        libraryRefreshKey++
                    }
                })
            },
            dismissButton = {
                NovaButton(text = "रद्द करें", onClick = { pendingBiometricRemoval = null }, type = NovaButtonType.TEXT)
            }
        )
    }
}

@Composable
private fun LibraryEntry(
    title: String,
    detail: String,
    action: String,
    onClick: () -> Unit,
    secondaryAction: String? = null,
    onSecondaryClick: (() -> Unit)? = null
) {
    val colors = LocalNovaColors.current
    NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = colors.textPrimary)
            Text(detail, color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = action,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.PRIMARY
            )
            if (secondaryAction != null && onSecondaryClick != null) {
                NovaButton(
                    text = secondaryAction,
                    onClick = onSecondaryClick,
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
        }
    }
}


/** Local fingerprint for diagnostics only; this does not authenticate the publisher. */
private fun sha256ForLibrary(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        } finally {
            buffer.fill(0)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }


}
