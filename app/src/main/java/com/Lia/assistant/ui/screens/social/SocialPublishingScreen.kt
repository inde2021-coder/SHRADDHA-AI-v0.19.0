package com.Lia.assistant.ui.screens.social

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
    var scheduledAt by remember { mutableStateOf(Instant.now().plusSeconds(3600).toString()) }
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
    var status by remember { mutableStateOf("Choose a platform, review the exact post, then publish now or schedule it.") }
    var scheduledPosts by remember { mutableStateOf<JSONArray?>(null) }
    var sharedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var attachedSharedPath by remember { mutableStateOf("") }
    var needsManualReview by remember { mutableStateOf(false) }
    var showManualRetryConfirmation करें by remember { mutableStateOf(false) }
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
            status = if (sharedFiles.isEmpty()) "Shared files are no longer available in the private inbox."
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
                        status = "Media uploaded to your Firebase storage. Meta receives its URL only when you confirm publishing."
                    } else {
                        val payload = SocialPublishingClient.encodeBinaryMedia(context, uri, selectedPlatform, selectedMediaKind)
                        mediaBase64 = payload.getString("mediaBase64")
                        mediaMimeType = payload.getString("mimeType")
                        mediaFileName = payload.getString("fileName")
                        mediaUrl = ""
                        status = "Media prepared locally (${(mediaBase64.length * 3L / 4L / 1024L)} KiB). It is sent to the selected provider only after final confirmation."
                    }
                }
                result.onFailure { status = "Media preparation failed: " + (it.message ?: "unknown error") }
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
                    "telegram", "mastodon", "x" -> SocialPublishingClient.encodeSharedBinaryMediaFile(file, platform, selectedKind).also {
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
                status = "Shared media attached to the draft. Review the exact post and confirm before publishing."
            }.onFailure { status = "Could not attach shared media: ${it.message ?: "unsupported file"}" }
            busy = false
        }
    }

    fun loadPosts() {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { SocialPublishingClient.list(context) }
            result.onSuccess { scheduledPosts = it.optJSONArray("posts") ?: JSONArray(); status = "Loaded scheduled post history." }
                .onFailure { status = "Could not load schedule: ${it.message}" }
            busy = false
        }
    }

    fun cancelPost(id: String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { SocialPublishingClient.cancel(context, id) }
            status = result.fold({ "Scheduled post cancelled." }, { "रद्द करें failed: ${it.message}" })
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
                        "Provider accepted the post: $it"
                    } else "Scheduled post saved: $it"
                },
                { error ->
                    val uncertain = when (error) {
                        is SocialPublishRequestException -> error.requiresManualReview
                        is IOException -> action == "publish"
                        else -> false
                    }
                    if (action == "publish" && uncertain) {
                        needsManualReview = true
                        "PUBLISH OUTCOME UNKNOWN / DUPLICATE BLOCKED: Open the selected platform account and check whether this exact post already exists. Do not retry until you have inspected it."
                    } else {
                        "Not submitted: ${error.message ?: "unknown error"}"
                    }
                }
            )
            busy = false
            pendingAction = ""
        }
    }

    Column(Modifier.fillMaxSize().nightSky().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NovaTopBar(title = "सोशल पब्लिशर", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "वापस", tint = colors.textPrimary)
            }
        })
        NovaButton(
            text = "OPEN YOUTUBE VIDEO PUBLISHER",
            onClick = { navController.navigate("youtube_publisher") { launchSingleTop = true } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            type = NovaButtonType.SECONDARY
        )
        NovaGlassCard {
            Text("प्लेटफ़ॉर्म", color = colors.accent)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                platforms.forEach { item ->
                    FilterChip(selected = platform == item, onClick = { platform = item; mediaUrl = ""; mediaBase64 = ""; mediaMimeType = ""; mediaFileName = ""; mediaKind = "image"; attachedSharedPath = "" }, enabled = !busy && !mediaPickerOpen, modifier = Modifier.fillMaxWidth(), label = { Text(item.replaceFirstChar { it.uppercase() }) })
                }
            }
            OutlinedTextField(value = text, onValueChange = { text = if (platform == "x") it.takeCodePoints(280) else it.take(5000) }, label = { Text("पोस्ट का टेक्स्ट") }, modifier = Modifier.fillMaxWidth(), minLines = 6)
            Text(if (platform == "x") "${text.codePointCount(0, text.length)}/280 अक्षर • X के weighted-length नियम अधिक सख्त हो सकते हैं" else "${text.length}/5000 characters", color = colors.textSecondary)
            if (platform == "x") Text("X supports text, JPEG/PNG images, MP4 video and GIF attachments (up to 8 MiB per media file in this build). Connect your X account below; OAuth tokens stay encrypted on the backend.", color = colors.textSecondary)
            if (platform == "x") {
                Text(if (xConnected) "X account is connected with OAuth 2.0." else "Connect your X account with OAuth 2.0 PKCE. Shraddha never asks you to paste an X password or access token.", color = colors.textSecondary)
                NovaButton(text = if (xConnected) "X अकाउंट फिर कनेक्ट करें" else "X अकाउंट कनेक्ट करें", onClick = {
                    busy = true
                    scope.launch {
                        val result = runCatching { SocialPublishingClient.startXOAuth(context) }
                        result.onSuccess { authUrl ->
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))) }
                                .onSuccess { status = "Complete X authorization in the browser, then return and tap कनेक्शन जाँचें." }
                                .onFailure { status = "Could not open the X authorization page: " + (it.message ?: "unknown error") }
                        }.onFailure { status = "X OAuth could not start: " + (it.message ?: "check gateway OAuth configuration") }
                        busy = false
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(text = "कनेक्शन जाँचें", onClick = {
                        busy = true
                        scope.launch {
                            runCatching { SocialPublishingClient.xOAuthStatus(context) }
                                .onSuccess { xConnected = it; status = if (it) "X account connection verified. Publishing uses your encrypted server-side OAuth session." else "X account is not connected yet. Complete the browser consent flow first." }
                                .onFailure { status = "Could not check X connection: " + (it.message ?: "unknown error") }
                            busy = false
                        }
                    }, enabled = !busy, modifier = Modifier.weight(1f), type = NovaButtonType.SECONDARY)
                    NovaButton(text = "डिस्कनेक्ट करें", onClick = {
                        busy = true
                        scope.launch {
                            runCatching { SocialPublishingClient.disconnectXOAuth(context) }
                                .onSuccess { xConnected = false; status = "X disconnected; encrypted tokens deleted from the gateway. For provider-side revocation, remove Shraddha AI from your X account's connected apps." }
                                .onFailure { status = "Could not disconnect X: " + (it.message ?: "unknown error") }
                            busy = false
                        }
                    }, enabled = !busy && xConnected, modifier = Modifier.weight(1f), type = NovaButtonType.TEXT)
                }
            }
            if (platform == "instagram" || platform == "facebook") {
                Text(if (platform == "instagram") "Instagram मीडिया प्रकार" else "Facebook Page मीडिया प्रकार", color = colors.accent)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (if (platform == "instagram") listOf("image", "reel", "story_image", "story_video") else listOf("image", "video")).forEach { kind ->
                        FilterChip(selected = mediaKind == kind, enabled = !busy && !mediaPickerOpen, onClick = { mediaKind = kind }, modifier = Modifier.fillMaxWidth(), label = { Text(kind.replace('_', ' ').replaceFirstChar { it.uppercase() }) })
                    }
                }
                OutlinedTextField(value = mediaUrl, onValueChange = { mediaUrl = it.take(2048) }, label = { Text("पब्लिक HTTPS मीडिया URL") }, modifier = Modifier.fillMaxWidth())
                NovaButton(text = if (busy) "UPLOADING…" else "मीडिया चुनें और अपलोड करें", onClick = {
                    val types = if (mediaKind in setOf("image", "story_image")) arrayOf("image/jpeg", "image/png", "image/webp") else arrayOf("video/mp4")
                    pickerPlatform = platform
                    pickerMediaKind = mediaKind
                    mediaPickerOpen = true
                    runCatching { mediaPicker.launch(types) }
                        .onFailure {
                            mediaPickerOpen = false
                            status = "Could not open media picker: ${it.message ?: "unknown error"}"
                        }
                }, enabled = !busy && !mediaPickerOpen, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Text("Maximum 100 MiB. Files are stored under your Firebase account; the download URL is shared with the selected social provider only when you publish or schedule.", color = colors.textSecondary)
                Text("Meta must be able to fetch this public HTTPS URL. Instagram supports Feed, Reel and Story; Facebook Pages support image and video posts. Credentials stay on the backend.", color = colors.textSecondary)
            }
        }
        if (sharedFiles.isNotEmpty()) {
            NovaGlassCard {
                Text("दूसरे ऐप से साझा", color = colors.accent)
                Text("Files are copied into Shraddha AI private storage first. Select the destination platform above, then attach a file. Only one file is attached per post.", color = colors.textSecondary)
                sharedFiles.forEach { file ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name, color = colors.textPrimary)
                            Text("${(file.length() / 1024L)} KiB", color = colors.textSecondary)
                        }
                        NovaButton(
                            text = if (attachedSharedPath == file.absolutePath) "ATTACHED" else "ATTACH",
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
                            status = "Choose a new ${kind} file to attach."
                        }, modifier = Modifier.fillMaxWidth(), label = { Text(kind.replaceFirstChar { it.uppercase() }) })
                    }
                }
                NovaButton(text = if (busy) "PREPARING…" else "इमेज / वीडियो चुनें (अधिकतम 8 MiB)", onClick = {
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
                            status = "Could not open media picker: ${it.message ?: "unknown error"}"
                        }
                }, enabled = !busy && !mediaPickerOpen, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                Text(
                    if (mediaBase64.isNotBlank()) "Attached: ${mediaFileName} • ${mediaMimeType}" else "Image/video is encoded on-device and uploaded only after you confirm the exact post.",
                    color = colors.textSecondary
                )
                Text("Binary media is limited to 8 MiB for X, Telegram and Mastodon. X supports JPEG/PNG images, MP4 video and GIF; Telegram/Mastodon formats follow their provider limits. Scheduled binary-media posts are not supported yet.", color = colors.textSecondary)
            }
        }

        NovaGlassCard {
            Text("स्थायी शेड्यूल", color = colors.accent)
            OutlinedTextField(value = scheduledAt, onValueChange = { scheduledAt = it.take(48) }, label = { Text("टाइमज़ोन सहित ISO-8601 तारीख/समय") }, modifier = Modifier.fillMaxWidth())
            Text("Use ISO-8601 with a timezone. Instagram Feed/Reel/Story and Facebook Page image/video scheduling use the selected media type and a public HTTPS media URL. Telegram and Mastodon currently schedule text-only posts; attached binary media must be published immediately. Scheduling requires Firebase sign-in and backend Firebase Admin credentials. Ambiguous provider outcomes are not blindly retried.", color = colors.textSecondary)
        }
        NovaGlassCard {
            Text(status, color = colors.textSecondary)
            if (needsManualReview) {
                Text("दोबारा प्रयास करने से पहले मैन्युअल जाँच आवश्यक है।", color = colors.textSecondary)
                NovaButton(
                    text = "I CHECKED THE ACCOUNT — ALLOW ONE NEW ATTEMPT",
                    onClick = { showManualRetryConfirmation करें = true },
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
                            Text("MANUAL REVIEW REQUIRED: ${post.optString("lastError")}", color = colors.textSecondary)
                        }
                        if (post.optString("mediaKind").isNotBlank()) Text("Media: ${post.optString("mediaKind")} • ${post.optString("mediaUrl")}", color = colors.textSecondary)
                        Text(post.optString("text"), color = colors.textPrimary)
                        if (post.optString("status") == "pending") {
                            NovaButton(text = "शेड्यूल पोस्ट रद्द करें", onClick = { cancelPost(post.optString("id")) }, enabled = !busy, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                NovaButton(text = "अभी प्रकाशित करें", onClick = { pendingAction = "publish" }, enabled = !busy && text.isNotBlank() && ( platform !in setOf("instagram", "facebook") || mediaUrl.startsWith("https://") && mediaKind in if (platform == "instagram") setOf("image", "reel", "story_image", "story_video") else setOf("image", "video")), modifier = Modifier.fillMaxWidth())
                NovaButton(text = "शेड्यूल करें", onClick = { pendingAction = "schedule" }, enabled = !busy && text.isNotBlank() && mediaBase64.isBlank() && (platform !in setOf("instagram", "facebook") || mediaUrl.startsWith("https://") && mediaKind in if (platform == "instagram") setOf("image", "reel", "story_image", "story_video") else setOf("image", "video")), modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            }
        }
    }

    if (showManualRetryConfirmation करें) {
        AlertDialog(
            onDismissRequest = { if (!busy) showManualRetryConfirmation करें = false },
            title = { Text("अकाउंट जाँच की पुष्टि करें") },
            text = { Text("Only continue if you opened ${platform.uppercase()} yourself and verified that this exact post is not already present. This clears the local retry ID for this content; the next publish still requires a new exact-preview confirmation. If you are unsure, cancel.") },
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
                    showManualRetryConfirmation करें = false
                    if (uiCleared || voiceCleared) {
                        needsManualReview = false
                        status = "Local retry ID cleared after your account inspection. Review the post again and tap अभी प्रकाशित करें for a fresh confirmation."
                    } else {
                        status = "Could not clear the local retry key. No new publish request was created."
                    }
                }, enabled = !busy) { Text("मैंने जाँच लिया, पोस्ट मौजूद नहीं है") }
            },
            dismissButton = { TextButton(onClick = { showManualRetryConfirmation करें = false }, enabled = !busy) { Text("रद्द करें") } }
        )
    }

    if (pendingAction.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { if (!busy) pendingAction = "" },
            title = { Text(if (pendingAction == "publish") "सटीक पोस्ट की पुष्टि करें" else "शेड्यूल पोस्ट की पुष्टि करें") },
            text = { Text(
                "Platform: ${platform.uppercase()}\n" +
                    (if (platform == "instagram" || platform == "facebook") "Media: $mediaKind\nURL: $mediaUrl\n" else if (mediaBase64.isNotBlank()) "Attachment: $mediaKind • $mediaFileName • $mediaMimeType\n" else "") +
                    "\n${text.trim()}\n\n" +
                    (if (pendingAction == "schedule") "Scheduled at: $scheduledAt" else "Publish immediately")
            ) },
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
