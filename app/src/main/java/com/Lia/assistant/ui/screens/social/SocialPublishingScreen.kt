package com.Lia.assistant.ui.screens.social

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import android.net.Uri
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import `in`.shraddha.ai.social.SocialPublishingClient
import `in`.shraddha.ai.social.SocialPublishRequestException
import `in`.shraddha.ai.link.DeviceLinkManager
import com.Lia.assistant.agent.social.SocialShareHandoff
import java.io.File
import java.io.IOException
import kotlinx.coroutines.launch
import java.time.Instant
import org.json.JSONArray

@Composable
fun SocialPublishingScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    val platforms = listOf("telegram", "mastodon", "bluesky", "linkedin", "facebook", "instagram", "x")
    var platform by remember { mutableStateOf("telegram") }
    var text by remember { mutableStateOf("") }
    var scheduledAt by remember { mutableStateOf("") }
    var mediaKind by remember { mutableStateOf("image") }
    var mediaUrl by remember { mutableStateOf("") }
    var mediaBase64 by remember { mutableStateOf("") }
    var mediaMimeType by remember { mutableStateOf("") }
    var mediaFileName by remember { mutableStateOf("") }
    var pendingAction by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var mediaPickerOpen by remember { mutableStateOf(false) }
    var pickerPlatform by remember { mutableStateOf("telegram") }
    var pickerMediaKind by remember { mutableStateOf("image") }
    var status by remember { mutableStateOf("प्लेटफ़ॉर्म चुनें, पोस्ट की समीक्षा करें और फिर अभी प्रकाशित करें या समय तय करें।") }
    var scheduledPosts by remember { mutableStateOf<JSONArray?>(null) }
    var sharedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var attachedSharedPath by remember { mutableStateOf("") }
    var needsManualReview by remember { mutableStateOf(false) }
    var showManualRetryConfirmation by remember { mutableStateOf(false) }
    var xConnected by remember { mutableStateOf(false) }

    LaunchedEffect(platform) {
        if (platform == "x") {
            runCatching { SocialPublishingClient.xOAuthStatus(context) }
                .onSuccess { xConnected = it }
        } else {
            xConnected = false
        }
    }
    LaunchedEffect(SocialShareHandoff.pendingPaths) {
        if (SocialShareHandoff.pendingPaths.isNotEmpty()) {
            sharedFiles = SocialShareHandoff.consumeFiles()
            attachedSharedPath = ""
            status = if (sharedFiles.isEmpty()) "शेयर की गई फ़ाइलें अब निजी इनबॉक्स में उपलब्ध नहीं हैं।"
                else "${sharedFiles.size} shared file(s) ready. Choose a platform, then attach one file to the post."
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        mediaPickerOpen = false
        val selectedPlatform = pickerPlatform
        val selectedMediaKind = pickerMediaKind
        if (uri != null && !busy) {
            busy = true
            scope.launch {
                val result = runCatching {
                    if (selectedPlatform == "instagram" || selectedPlatform == "facebook") {
                        val url = SocialPublishingClient.uploadMedia(context, uri, selectedPlatform, selectedMediaKind)
                        mediaUrl = url
                        mediaBase64 = ""
                        mediaMimeType = ""
                        mediaFileName = ""
                        status = "मीडिया आपकी Firebase स्टोरेज में अपलोड हो गया। Meta को इसका URL तभी मिलेगा जब आप पब्लिश करने की पुष्टि करेंगे।"
                    } else {
                        val payload = SocialPublishingClient.encodeBinaryMedia(context, uri, selectedPlatform, selectedMediaKind)
                        mediaBase64 = payload.getString("mediaBase64")
                        mediaMimeType = payload.getString("mimeType")
                        mediaFileName = payload.getString("fileName")
                        mediaUrl = ""
                        status = "मीडिया डिवाइस पर तैयार है (${(mediaBase64.length * 3L / 4L / 1024L)} KiB)। अंतिम पुष्टि के बाद ही चुने गए प्लेटफ़ॉर्म को भेजा जाएगा।"
                    }
                }
                result.onFailure { status = "मीडिया तैयार करना विफल: " + (it.message ?: "अज्ञात त्रुटि") }
                busy = false
            }
        }
    }

    fun attachSharedFile(file: File) {
        if (busy || !file.isFile) return
        busy = true
        scope.launch {
            val extension = file.extension.lowercase()
            val video = extension in setOf("mp4", "mov", "webm")
            val selectedKind = when {
                platform == "x" && extension == "gif" -> "gif"
                platform == "x" && video -> "video"
                platform == "instagram" && video -> "reel"
                platform == "facebook" && video -> "video"
                video -> "video"
                else -> "image"
            }
            val result = runCatching {
                when (platform) {
                    "instagram", "facebook" -> SocialPublishingClient.uploadSharedMediaFile(context, file, platform, selectedKind)
                        .also { mediaUrl = it; mediaBase64 = ""; mediaMimeType = ""; mediaFileName = "" }
                    "telegram", "mastodon", "x" -> SocialPublishingClient.encodeSharedBinaryMediaFile(context, file, platform, selectedKind).also {
                        mediaBase64 = it.getString("mediaBase64")
                        mediaMimeType = it.getString("mimeType")
                        mediaFileName = it.getString("fileName")
                        mediaUrl = ""
                    }.toString()
                    else -> error("Shared media publishing is not supported for ${platform.uppercase()} yet.")
                }
            }
            result.onSuccess {
                mediaKind = selectedKind
                attachedSharedPath = file.absolutePath
                status = "शेयर किया गया मीडिया ड्राफ़्ट में जुड़ गया। पब्लिश करने से पहले पोस्ट जाँचकर पुष्टि करें।"
            }.onFailure { status = "शेयर किया गया मीडिया नहीं जुड़ सका: ${it.message ?: "असमर्थित फ़ाइल"}" }
            busy = false
        }
    }

    fun loadPosts() {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { SocialPublishingClient.list(context) }
            result.onSuccess { scheduledPosts = it.optJSONArray("posts") ?: JSONArray(); status = "Loaded scheduled post history." }
                .onFailure { status = "शेड्यूल लोड नहीं हो सका: ${it.message}" }
            busy = false
        }
    }

    fun cancelPost(id: String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { SocialPublishingClient.cancel(context, id) }
            status = result.fold({ "शेड्यूल पोस्ट रद्द कर दी गई।" }, { "पोस्ट रद्द करना विफल: ${it.message}" })
            busy = false
            loadPosts()
        }
    }

    fun run(action: String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching {
                when (action) {
                    "publish" -> SocialPublishingClient.publish(
                        context, platform, text.trim(),
                        mediaKind.takeIf { platform in setOf("instagram", "facebook") || (platform in setOf("telegram", "mastodon", "x") && mediaBase64.isNotBlank()) },
                        mediaUrl.trim().takeIf { platform == "instagram" || platform == "facebook" },
                        mediaBase64.takeIf { it.isNotBlank() },
                        mediaMimeType.takeIf { it.isNotBlank() },
                        mediaFileName.takeIf { it.isNotBlank() }
                    ).toString()
                    else -> SocialPublishingClient.schedule(context, platform, text.trim(), scheduledAt.trim(), mediaKind = mediaKind.takeIf { platform == "instagram" || platform == "facebook" }, mediaUrl = mediaUrl.trim().takeIf { platform == "instagram" || platform == "facebook" }).toString()
                }
            }
            status = result.fold(
                {
                    if (action == "publish") {
                        needsManualReview = false
                        mediaBase64 = ""
                        mediaMimeType = ""
                        mediaFileName = ""
                        "प्लेटफ़ॉर्म ने पोस्ट स्वीकार की: $it"
                    } else "शेड्यूल पोस्ट सेव हो गई: $it"
                },
                { error ->
                    val uncertain = when (error) {
                        is SocialPublishRequestException -> error.requiresManualReview
                        is IOException -> action == "publish"
                        else -> false
                    }
                    if (action == "publish" && uncertain) {
                        needsManualReview = true
                        "पब्लिश परिणाम स्पष्ट नहीं / डुप्लिकेट रोक दिया गया: चुना हुआ प्लेटफ़ॉर्म खोलकर जाँचें कि यही पोस्ट पहले से मौजूद है या नहीं। जाँच पूरी होने तक दोबारा प्रयास न करें।"
                    } else {
                        "अनुरोध नहीं भेजा गया: ${error.message ?: "अज्ञात त्रुटि"}"
                    }
                }
            )
            busy = false
            pendingAction = ""
        }
    }

    Column(Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NovaTopBar(title = "सोशल पब्लिशर", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })
        NovaButton(
            text = "YouTube वीडियो पब्लिशर खोलें",
            onClick = { navController.navigate("youtube_publisher") { launchSingleTop = true } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            type = NovaButtonType.SECONDARY
        )
        NovaGlassCard {
            Text("प्लेटफ़ॉर्म", color = colors.accent)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                platforms.forEach { item ->
                    FilterChip(
                        selected = platform == item,
                        onClick = { platform = item; mediaUrl = ""; mediaBase64 = ""; mediaMimeType = ""; mediaFileName = ""; mediaKind = "image"; attachedSharedPath = "" },
                        enabled = !busy && !mediaPickerOpen,
                        label = {
                        Text(
                            when (item) {
                                "telegram" -> "टेलीग्राम"
                                "mastodon" -> "मैस्टोडॉन"
                                "bluesky" -> "ब्लूस्काई"
                                "linkedin" -> "लिंक्डइन"
                                "facebook" -> "फ़ेसबुक"
                                "instagram" -> "इंस्टाग्राम"
                                "x" -> "X"
                                else -> item
                            },
                            maxLines = 1
                        )
                    }
                    )
                }
            }
            OutlinedTextField(value = text, onValueChange = { text = if (platform == "x") it.takeCodePoints(280) else it.take(5000) }, placeholder = { Text("पोस्ट का टेक्स्ट लिखें…") }, modifier = Modifier.fillMaxWidth(), minLines = 6)
            Text(if (platform == "x") "${text.codePointCount(0, text.length)}/280 अक्षर • X के weighted-length नियम अधिक सख्त हो सकते हैं" else "${text.length}/5000 अक्षर", color = colors.textSecondary)
            if (platform == "x") Text("X पर टेक्स्ट, JPEG/PNG इमेज, MP4 वीडियो और GIF अटैचमेंट (इस संस्करण में हर मीडिया फ़ाइल अधिकतम 8 MiB) समर्थित हैं। नीचे X अकाउंट कनेक्ट करें; OAuth टोकन बैकएंड पर एन्क्रिप्टेड रहते हैं।", color = colors.textSecondary)
            if (platform == "x") {
                Text(if (xConnected) "X अकाउंट OAuth 2.0 से कनेक्ट है।" else "X अकाउंट को OAuth 2.0 PKCE से कनेक्ट करें। Shraddha आपसे X पासवर्ड या access token कॉपी-पेस्ट करने को नहीं कहता।", color = colors.textSecondary)
                NovaButton(text = if (xConnected) "X अकाउंट फिर कनेक्ट करें" else "X अकाउंट कनेक्ट करें", onClick = {
                    busy = true
                    scope.launch {
                        val result = runCatching { SocialPublishingClient.startXOAuth(context) }
                        result.onSuccess { authUrl ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))) }
                                .onSuccess { status = "ब्राउज़र में X की अनुमति पूरी करें, फिर वापस आकर 'कनेक्शन जाँचें' दबाएँ।" }
                                .onFailure { status = "X अनुमति पेज नहीं खुला: " + (it.message ?: "अज्ञात त्रुटि") }
                        }.onFailure { status = "X OAuth शुरू नहीं हो सका: " + (it.message ?: "गेटवे की OAuth सेटिंग जाँचें") }
                        busy = false
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(text = "कनेक्शन जाँचें", onClick = {
                        busy = true
                        scope.launch {
                            runCatching { SocialPublishingClient.xOAuthStatus(context) }
                                .onSuccess { xConnected = it; status = if (it) "X अकाउंट कनेक्शन सत्यापित है। पब्लिश करने के लिए सर्वर पर सुरक्षित OAuth सेशन उपयोग होगा।" else "X अकाउंट अभी कनेक्ट नहीं है। पहले ब्राउज़र में अनुमति प्रक्रिया पूरी करें।" }
                                .onFailure { status = "X कनेक्शन जाँचा नहीं जा सका: " + (it.message ?: "अज्ञात त्रुटि") }
                            busy = false
                        }
                    }, enabled = !busy, modifier = Modifier.weight(1f), type = NovaButtonType.SECONDARY)
                    NovaButton(text = "डिस्कनेक्ट करें", onClick = {
                        busy = true
                        scope.launch {
                            runCatching { SocialPublishingClient.disconnectXOAuth(context) }
                                .onSuccess { xConnected = false; status = "X डिस्कनेक्ट हो गया; गेटवे से एन्क्रिप्टेड टोकन हटा दिए गए। X की ओर से अनुमति रद्द करने के लिए कनेक्टेड ऐप्स से Shraddha AI हटाएँ।" }
                                .onFailure { status = "X डिस्कनेक्ट नहीं हो सका: " + (it.message ?: "अज्ञात त्रुटि") }
                            busy = false
                        }
                    }, enabled = !busy && xConnected, modifier = Modifier.weight(1f), type = NovaButtonType.TEXT)
                }
            }
            if (platform == "instagram" || platform == "facebook") {
                Text(if (platform == "instagram") "Instagram मीडिया प्रकार" else "Facebook Page मीडिया प्रकार", color = colors.accent)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (if (platform == "instagram") listOf("image", "reel", "story_image", "story_video") else listOf("image", "video")).forEach { kind ->
                        FilterChip(selected = mediaKind == kind, enabled = !busy && !mediaPickerOpen, onClick = { mediaKind = kind }, modifier = Modifier.fillMaxWidth(), label = { Text(
                            when (kind) {
                                "image" -> "इमेज"
                                "video" -> "वीडियो"
                                "reel" -> "रील"
                                "story_image" -> "स्टोरी इमेज"
                                "story_video" -> "स्टोरी वीडियो"
                                "gif" -> "GIF"
                                else -> kind
                            },
                            maxLines = 1
                        ) })
                    }
                }
                OutlinedTextField(value = mediaUrl, onValueChange = { mediaUrl = it.take(2048) }, placeholder = { Text("पब्लिक HTTPS मीडिया URL") }, modifier = Modifier.fillMaxWidth())
                NovaButton(text = if (busy) "अपलोड हो रहा है…" else "मीडिया चुनें और अपलोड करें", onClick = {
                    val types = if (mediaKind in setOf("image", "story_image")) arrayOf("image/jpeg", "image/png", "image/webp") else arrayOf("video/mp4")
                    pickerPlatform = platform
                    pickerMediaKind = mediaKind
                    mediaPickerOpen = true
                    runCatching { mediaPicker.launch(types) }
                        .onFailure {
                            mediaPickerOpen = false
                            status = "मीडिया चुनने का विकल्प नहीं खुला: ${it.message ?: "अज्ञात त्रुटि"}"
                        }
                }, enabled = !busy && !mediaPickerOpen, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Text("अधिकतम 100 MiB। फ़ाइलें आपके Firebase अकाउंट में रहेंगी; डाउनलोड URL केवल पब्लिश या शेड्यूल की पुष्टि पर चुने गए प्लेटफ़ॉर्म से साझा होगा।", color = colors.textSecondary)
                Text("Meta इस सार्वजनिक HTTPS URL को एक्सेस कर सके, यह ज़रूरी है। Instagram पर Feed, Reel और Story; Facebook Pages पर इमेज और वीडियो पोस्ट समर्थित हैं। लॉगिन जानकारी बैकएंड पर सुरक्षित रहती है।", color = colors.textSecondary)
            }
        }
        if (sharedFiles.isNotEmpty()) {
            NovaGlassCard {
                Text("दूसरे ऐप से साझा", color = colors.accent)
                Text("फ़ाइलें पहले Shraddha AI की निजी स्टोरेज में कॉपी होती हैं। ऊपर प्लेटफ़ॉर्म चुनकर फ़ाइल जोड़ें। हर पोस्ट में केवल एक फ़ाइल जोड़ी जा सकती है।", color = colors.textSecondary)
                sharedFiles.forEach { file ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = colors.textPrimary)
                            Text("${(file.length() / 1024L)} KiB", color = colors.textSecondary)
                        }
                        NovaButton(
                            text = if (attachedSharedPath == file.absolutePath) "जुड़ गया" else "जोड़ें",
                            onClick = { attachSharedFile(file) },
                            enabled = !busy && attachedSharedPath != file.absolutePath,
                            type = NovaButtonType.SECONDARY
                        )
                    }
                }
            }
        }

        if (platform in setOf("telegram", "mastodon", "x")) {
            NovaGlassCard {
                Text("मीडिया पोस्ट करें", color = colors.accent)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (if (platform == "x") listOf("image", "video", "gif") else listOf("image", "video")).forEach { kind ->
                        FilterChip(selected = mediaKind == kind, enabled = !busy && !mediaPickerOpen, onClick = {
                            mediaKind = kind
                            mediaBase64 = ""
                            mediaMimeType = ""
                            mediaFileName = ""
                            status = "जोड़ने के लिए नई ${kind} फ़ाइल चुनें।"
                        }, modifier = Modifier.fillMaxWidth(), label = { Text(if (kind == "image") "इमेज" else if (kind == "video") "वीडियो" else "GIF", maxLines = 1) })
                    }
                }
                NovaButton(text = if (busy) "तैयार हो रहा है…" else "इमेज / वीडियो चुनें (अधिकतम 8 MiB)", onClick = {
                    val types = when {
                        platform == "x" && mediaKind == "image" -> arrayOf("image/jpeg", "image/png")
                        platform == "x" && mediaKind == "video" -> arrayOf("video/mp4")
                        platform == "x" && mediaKind == "gif" -> arrayOf("image/gif")
                        mediaKind == "image" && platform == "telegram" -> arrayOf("image/jpeg", "image/png")
                        mediaKind == "image" -> arrayOf("image/jpeg", "image/png", "image/webp")
                        platform == "telegram" -> arrayOf("video/mp4")
                        else -> arrayOf("video/mp4", "video/quicktime")
                    }
                    mediaBase64 = ""
                    mediaMimeType = ""
                    mediaFileName = ""
                    pickerPlatform = platform
                    pickerMediaKind = mediaKind
                    mediaPickerOpen = true
                    runCatching { mediaPicker.launch(types) }
                        .onFailure {
                            mediaPickerOpen = false
                            status = "मीडिया चुनने का विकल्प नहीं खुला: ${it.message ?: "अज्ञात त्रुटि"}"
                        }
                }, enabled = !busy && !mediaPickerOpen, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Text(
                    if (mediaBase64.isNotBlank()) "अटैच फ़ाइल: ${mediaFileName} • ${mediaMimeType}" else "इमेज/वीडियो डिवाइस पर तैयार होगा और पोस्ट की पुष्टि के बाद ही अपलोड होगा।",
                    color = colors.textSecondary
                )
                Text("X, Telegram और Mastodon के लिए मीडिया फ़ाइल की सीमा 8 MiB है। X पर JPEG/PNG इमेज, MP4 वीडियो और GIF समर्थित हैं; Telegram/Mastodon की सीमा उनके नियमों के अनुसार है। मीडिया अटैचमेंट वाली शेड्यूल पोस्ट अभी समर्थित नहीं हैं।", color = colors.textSecondary)
            }
        }

        NovaGlassCard {
            Text("स्थायी शेड्यूल", color = colors.accent)
            OutlinedTextField(value = scheduledAt, onValueChange = { scheduledAt = it.take(48) }, placeholder = { Text("टाइमज़ोन सहित ISO-8601 तारीख/समय") }, modifier = Modifier.fillMaxWidth())
            Text("टाइमज़ोन सहित ISO-8601 फ़ॉर्मेट उपयोग करें। Instagram Feed/Reel/Story और Facebook Page इमेज/वीडियो शेड्यूल करने के लिए चुना गया मीडिया प्रकार और सार्वजनिक HTTPS URL चाहिए। Telegram और Mastodon पर अभी केवल टेक्स्ट पोस्ट शेड्यूल होती हैं; अटैच मीडिया तुरंत पब्लिश करना होगा। शेड्यूलिंग के लिए Firebase साइन-इन और बैकएंड Firebase Admin क्रेडेंशियल ज़रूरी हैं। अस्पष्ट परिणाम पर बिना जाँच दोबारा अनुरोध नहीं भेजा जाता।", color = colors.textSecondary)
        }
        NovaGlassCard {
            Text(status, color = colors.textSecondary)
            if (needsManualReview) {
                Text("दोबारा प्रयास करने से पहले मैन्युअल जाँच आवश्यक है।", color = colors.textSecondary)
                NovaButton(
                    text = "मैंने अकाउंट जाँच लिया — एक नया प्रयास करने दें",
                    onClick = { showManualRetryConfirmation = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaButton(text = "शेड्यूल रीफ़्रेश करें", onClick = { loadPosts() }, enabled = !busy, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
            scheduledPosts?.let { posts ->
                for (i in 0 until posts.length()) {
                    val post = posts.optJSONObject(i) ?: continue
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${post.optString("platform").uppercase()} • ${post.optString("status").uppercase()}", color = colors.accent)
                        Text(post.optString("scheduledAt"), color = colors.textSecondary)
                        if (post.optString("status") == "needs_review" && post.optString("lastError").isNotBlank()) {
                            Text("मैन्युअल जाँच ज़रूरी: ${post.optString("lastError")}", color = colors.textSecondary)
                        }
                        if (post.optString("mediaKind").isNotBlank()) Text("मीडिया: ${post.optString("mediaKind")} • ${post.optString("mediaUrl")}", color = colors.textSecondary)
                        Text(post.optString("text"), color = colors.textPrimary)
                        if (post.optString("status") == "pending") {
                            NovaButton(text = "शेड्यूल पोस्ट रद्द करें", onClick = { cancelPost(post.optString("id")) }, enabled = !busy, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NovaButton(text = "अभी प्रकाशित करें", onClick = { pendingAction = "publish" }, enabled = !busy && text.isNotBlank() && ( platform !in setOf("instagram", "facebook") || mediaUrl.startsWith("https://") && mediaKind in if (platform == "instagram") setOf("image", "reel", "story_image", "story_video") else setOf("image", "video")), modifier = Modifier.fillMaxWidth())
                NovaButton(text = "शेड्यूल करें", onClick = { pendingAction = "schedule" }, enabled = !busy && text.isNotBlank() && scheduledAt.isNotBlank() && mediaBase64.isBlank() && (platform !in setOf("instagram", "facebook") || mediaUrl.startsWith("https://") && mediaKind in if (platform == "instagram") setOf("image", "reel", "story_image", "story_video") else setOf("image", "video")), modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }

    if (showManualRetryConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!busy) showManualRetryConfirmation = false },
            title = { Text("अकाउंट जाँच की पुष्टि करें") },
            text = { Text("आगे तभी बढ़ें जब आपने स्वयं ${platform.uppercase()} खोलकर पुष्टि कर ली हो कि यही पोस्ट पहले से मौजूद नहीं है। इससे इस सामग्री की लोकल retry ID हटेगी; अगली बार पब्लिश करने से पहले नए प्रीव्यू की पुष्टि फिर भी ज़रूरी होगी। संदेह हो तो रद्द करें।") },
            confirmButton = {
                TextButton(onClick = {
                    val selectedKind = mediaKind.takeIf {
                        platform in setOf("instagram", "facebook") ||
                            (platform in setOf("telegram", "mastodon") && mediaBase64.isNotBlank())
                    }
                    val selectedUrl = mediaUrl.trim().takeIf { platform == "instagram" || platform == "facebook" }
                    val selectedBase64 = mediaBase64.takeIf { it.isNotBlank() }
                    val selectedMime = mediaMimeType.takeIf { it.isNotBlank() }
                    val selectedName = mediaFileName.takeIf { it.isNotBlank() }
                    val uiCleared = runCatching {
                        SocialPublishingClient.clearUncertainPublishRequest(
                            context, platform, text.trim(), selectedKind, selectedUrl,
                            selectedBase64, selectedMime, selectedName
                        )
                    }.getOrDefault(false)
                    val voiceCleared = runCatching {
                        DeviceLinkManager.clearUncertainVoiceSocialRequest(context, platform, text.trim(), true)
                    }.getOrDefault(false)
                    showManualRetryConfirmation = false
                    if (uiCleared || voiceCleared) {
                        needsManualReview = false
                        status = "अकाउंट जाँच के बाद लोकल retry ID हटा दी गई। पोस्ट दोबारा जाँचें और नई पुष्टि के लिए 'अभी प्रकाशित करें' दबाएँ।"
                    } else {
                        status = "लोकल retry key नहीं हट सकी। पब्लिश करने का कोई नया अनुरोध नहीं भेजा गया।"
                    }
                }, enabled = !busy) { Text("मैंने जाँच लिया, पोस्ट मौजूद नहीं है") }
            },
            dismissButton = { TextButton(onClick = { showManualRetryConfirmation = false }, enabled = !busy) { Text("रद्द करें") } }
        )
    }

    if (pendingAction.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { if (!busy) pendingAction = "" },
            title = { Text(if (pendingAction == "publish") "सटीक पोस्ट की पुष्टि करें" else "शेड्यूल पोस्ट की पुष्टि करें") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(
                        "Platform: ${platform.uppercase()}\n" +
                            (if (platform == "instagram" || platform == "facebook") "Media: $mediaKind\nURL: $mediaUrl\n" else if (mediaBase64.isNotBlank()) "Attachment: $mediaKind • $mediaFileName • $mediaMimeType\n" else "") +
                            "\n${text.trim()}\n\n" +
                            (if (pendingAction == "schedule") "Scheduled at: $scheduledAt" else "Publish immediately")
                    )
                }
            },
            confirmButton = { TextButton(onClick = { run(pendingAction) }, enabled = !busy) { Text("पुष्टि करें") } },
            dismissButton = { TextButton(onClick = { pendingAction = "" }, enabled = !busy) { Text("रद्द करें") } }
        )
    }
}

private fun String.takeCodePoints(maximum: Int): String {
    if (maximum <= 0 || isEmpty()) return ""
    val count = codePointCount(0, length)
    return if (count <= maximum) this else substring(0, offsetByCodePoints(0, maximum))
}
