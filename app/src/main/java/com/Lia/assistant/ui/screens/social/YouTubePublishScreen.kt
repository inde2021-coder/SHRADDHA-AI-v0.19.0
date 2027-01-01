package com.Lia.assistant.ui.screens.social

import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import `in`.shraddha.ai.social.YouTubeVideoPublisher
import `in`.shraddha.ai.social.YouTubePendingUpload
import `in`.shraddha.ai.social.YouTubeUploadRecovery
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import java.io.File

@Composable
fun YouTubePublishScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val recovery = remember(context) { YouTubeUploadRecovery(context) }
    var pendingUpload by remember { mutableStateOf(recovery.load().getOrNull()) }
    var videoFile by remember { mutableStateOf<File?>(null) }
    var mimeType by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var privacy by remember { mutableStateOf("private") }
    var accessToken by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Choose a video. Uploading uses authorization from your own Google OAuth account." else "वीडियो चुनें। अपलोड के लिए आपके अपने Google OAuth खाते की अनुमति उपयोग होगी।") }
    var publishedUrl by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val recoveryResult = recovery.load()
        if (recoveryResult.isFailure) {
            status = "YouTube की सेव की गई रिकवरी जानकारी पढ़ी नहीं जा सकी। नया अपलोड शुरू करने से पहले YouTube Studio जाँचें।"
        } else {
            recoveryResult.getOrNull()?.let { record ->
                pendingUpload = record
                val recovered = recovery.pendingFile(record)
                if (recovered != null) {
                    videoFile = recovered
                    mimeType = record.mimeType
                    title = record.title
                    description = record.description
                    tags = record.tags.joinToString(", ")
                    privacy = record.privacyStatus
                    status = "बीच में रुका YouTube अपलोड मिल गया है। Google खाता फिर से कनेक्ट करें, फिर सुरक्षित रूप से जारी रखें।"
                } else {
                    status = "YouTube अपलोड सेशन सेव है, लेकिन मूल वीडियो फ़ाइल नहीं मिली या बदल गई है। नया अपलोड शुरू करने से पहले YouTube Studio जाँचें।"
                }
            }
        }
    }

    val googleAuthorization = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            runCatching {
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken
            }.onSuccess { token ->
                accessToken = token.orEmpty()
                status = if (accessToken.length >= 20) "YouTube अपलोड के लिए Google खाते की अनुमति मिल गई।" else "Google ने उपयोग योग्य अपलोड एक्सेस टोकन नहीं दिया।"
            }.onFailure { error ->
                accessToken = ""
                status = "Google authorization failed: ${error.localizedMessage ?: "permission not granted"}"
            }
        } else {
            accessToken = ""
            status = "Google authorization cancelled. No video was uploaded."
        }
    }

    val chooseVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val type = context.contentResolver.getType(uri)
                            ?: when (uri.toString().substringAfterLast('.').lowercase()) {
                                "mp4" -> "video/mp4"
                                "webm" -> "video/webm"
                                "mov" -> "video/quicktime"
                                else -> error("Unsupported video type. Select MP4, WebM or MOV.")
                            }
                        require(type in setOf("video/mp4", "video/webm", "video/quicktime")) { "Select MP4, WebM or MOV video." }
                        val source = context.contentResolver.openInputStream(uri) ?: error("Cannot read selected video.")
                        val target = File.createTempFile("shraddha_youtube_", ".video", context.filesDir)
                        try {
                            source.use { input ->
                                target.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        require(total <= 20L * 1024L * 1024L * 1024L) { "Video exceeds the 20 GiB safety limit." }
                                        output.write(buffer, 0, count)
                                    }
                                }
                            }
                            require(target.length() > 0L) { "Selected video is empty." }
                            target to type
                        } catch (error: Exception) {
                            target.delete()
                            throw error
                        }
                    }
                }
                result.onSuccess {
                    recovery.clear(deleteVideo = true)
                    pendingUpload = null
                    videoFile?.delete()
                    videoFile = it.first
                    mimeType = it.second
                    status = "Video ready: ${it.first.length() / (1024 * 1024)} MB • ${it.second}"
                }.onFailure { status = "Video import failed: ${it.localizedMessage ?: "Unknown error"}" }
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }) { Text(if (isEnglishUi) "Back" else "वापस") }
            Text(if (isEnglishUi) "Publish to YouTube" else "YouTube पर प्रकाशित करें", modifier = Modifier.weight(1f).padding(top = 8.dp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text(if (isEnglishUi) "YouTube Data API v3 • interrupted uploads can be resumed" else "YouTube Data API v3 • बाधित अपलोड फिर से जारी किया जा सकता है")
        Text(if (isEnglishUi) "Required Google OAuth scope: https://www.googleapis.com/auth/youtube.upload. The access token is used in memory only and is not saved." else "आवश्यक Google OAuth scope: https://www.googleapis.com/auth/youtube.upload। Access token केवल मेमोरी में उपयोग होता है और सेव नहीं किया जाता।")
        Button(onClick = { chooseVideo.launch(arrayOf("video/mp4", "video/webm", "video/quicktime")) }, enabled = !busy) {
            Text(if (isEnglishUi) { if (videoFile == null) "Choose video" else "Change video" } else { if (videoFile == null) "वीडियो चुनें" else "वीडियो बदलें" })
        }
        videoFile?.let { Text("चुनी गई फ़ाइल: ${it.length() / (1024 * 1024)} MB") }
        OutlinedTextField(value = title, onValueChange = { title = it.take(100) }, placeholder = { Text(if (isEnglishUi) "Video title" else "वीडियो का शीर्षक") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        OutlinedTextField(value = description, onValueChange = { description = it.take(5000) }, placeholder = { Text(if (isEnglishUi) "Write a video description…" else "वीडियो का विवरण लिखें…") }, modifier = Modifier.fillMaxWidth(), minLines = 3, enabled = !busy)
        OutlinedTextField(value = tags, onValueChange = { tags = it.take(500) }, placeholder = { Text(if (isEnglishUi) "Tags (comma separated)" else "टैग (कॉमा से अलग करें)") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        Text(if (isEnglishUi) "Privacy" else "प्राइवेसी")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("private", "unlisted", "public").forEach { value ->
                val privacyLabel = when (value) { "private" -> if (isEnglishUi) "Private" else "निजी"; "unlisted" -> if (isEnglishUi) "Unlisted" else "लिंक वाले"; else -> if (isEnglishUi) "Public" else "सार्वजनिक" }
                if (privacy == value) Button(onClick = { privacy = value }, enabled = !busy) { Text(privacyLabel) }
                else OutlinedButton(onClick = { privacy = value }, enabled = !busy) { Text(privacyLabel) }
            }
        }
        Button(
            onClick = {
                status = "YouTube अपलोड के लिए Google अनुमति माँगी जा रही है…"
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/youtube.upload")))
                    .build()
                Identity.getAuthorizationClient(context)
                    .authorize(request)
                    .addOnSuccessListener { authorization ->
                        if (authorization.hasResolution()) {
                            val pending = authorization.pendingIntent
                            if (pending == null) {
                                status = "Google को अनुमति चाहिए, लेकिन सहमति स्क्रीन उपलब्ध नहीं हुई।"
                            } else {
                                googleAuthorization.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                            }
                        } else {
                            accessToken = authorization.accessToken.orEmpty()
                            status = if (accessToken.length >= 20) "YouTube अपलोड के लिए Google खाते की अनुमति मिल गई।"
                                else "Google ने अपलोड एक्सेस टोकन नहीं दिया।"
                        }
                    }
                    .addOnFailureListener { error ->
                        accessToken = ""
                        status = "Google अनुमति विफल: ${error.localizedMessage ?: "OAuth ऐप सेटिंग जाँचें"}"
                    }
            },
            enabled = !busy
        ) { Text(if (isEnglishUi) { if (accessToken.length >= 20) "Re-authorize Google account" else "Connect Google account" } else { if (accessToken.length >= 20) "Google अकाउंट की अनुमति फिर लें" else "Google अकाउंट कनेक्ट करें" }) }
        if (accessToken.length >= 20) {
            Text(if (isEnglishUi) "Google upload authorization is active for this screen session." else "इस स्क्रीन सत्र के लिए Google अपलोड अनुमति मिल गई है।")
            OutlinedButton(onClick = { accessToken = ""; status = "इस स्क्रीन से Google अकाउंट डिस्कनेक्ट हो गया।" }, enabled = !busy) {
                Text(if (isEnglishUi) "Disconnect Google" else "Google डिस्कनेक्ट करें")
            }
        } else {
            Text(if (isEnglishUi) "Google account authorization is requested securely. The access token remains in memory only." else "कनेक्ट करते समय Google खाते की अनुमति सुरक्षित रूप से माँगी जाती है। Access token केवल मेमोरी में रहता है।")
        }
        if (pendingUpload != null) {
            OutlinedButton(
                onClick = {
                    val record = pendingUpload ?: return@OutlinedButton
                    val selected = recovery.pendingFile(record)
                    if (selected == null) {
                        status = "मूल वीडियो उपलब्ध नहीं है या बदल गया है। दोबारा कोशिश से पहले YouTube Studio जाँचें।"
                        return@OutlinedButton
                    }
                    if (accessToken.length < 20) {
                        status = "अपलोड जारी रखने से पहले Google खाता फिर से कनेक्ट करें।"
                        return@OutlinedButton
                    }
                    busy = true
                    progress = 0f
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            YouTubeUploadRecovery.verifyFile(selected, record).getOrThrow()
                            YouTubeVideoPublisher().resume(record.uploadUrl, selected, record.mimeType, accessToken) { sent, total ->
                                mainHandler.post {
                                    progress = if (total > 0) sent.toFloat() / total.toFloat() else 0f
                                    status = "Resuming verified upload: ${(progress * 100).toInt()}%"
                                }
                            }
                        }
                        result.onSuccess {
                            recovery.clear(deleteVideo = true)
                            pendingUpload = null
                            publishedUrl = it.watchUrl
                            status = "Resumed upload completed. Verify processing in YouTube Studio."
                            videoFile = null
                            accessToken = ""
                        }.onFailure {
                            status = "Resume stopped safely: ${it.localizedMessage ?: "Unknown error"}. No blind retry was performed."
                            accessToken = ""
                        }
                        busy = false
                    }
                },
                enabled = !busy && pendingUpload != null && videoFile != null && accessToken.length >= 20,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (isEnglishUi) "Resume interrupted upload" else "रुका हुआ अपलोड जारी रखें") }
        }
        Button(
            onClick = {
                val selected = videoFile ?: return@Button
                val cleanTags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                busy = true
                progress = 0f
                publishedUrl = ""
                status = "Starting resumable upload…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        YouTubeVideoPublisher().publish(
                            video = selected,
                            mimeType = mimeType,
                            metadata = YouTubeVideoPublisher.Metadata(
                                title = title.trim(),
                                description = description,
                                privacyStatus = privacy,
                                tags = cleanTags
                            ),
                            oauthAccessToken = accessToken,
                            onProgress = { sent, total ->
                                mainHandler.post {
                                    progress = if (total > 0) sent.toFloat() / total.toFloat() else 0f
                                    status = "Uploading ${(progress * 100).toInt()}%"
                                }
                            },
                            onSessionCreated = { uploadUrl ->
                                val record = YouTubePendingUpload(
                                    uploadUrl = uploadUrl,
                                    fileName = selected.name,
                                    mimeType = mimeType,
                                    totalBytes = selected.length(),
                                    sha256 = YouTubeUploadRecovery.fingerprint(selected),
                                    title = title.trim(),
                                    description = description,
                                    privacyStatus = privacy,
                                    tags = cleanTags
                                )
                                recovery.save(record).getOrThrow()
                                mainHandler.post { pendingUpload = record }
                            }
                        )
                    }
                    result.onSuccess {
                        recovery.clear(deleteVideo = true)
                        pendingUpload = null
                        publishedUrl = it.watchUrl
                        status = "YouTube accepted the upload. Verify processing and visibility in YouTube Studio."
                        accessToken = ""
                        if (videoFile == selected) videoFile = null
                    }.onFailure {
                        status = "Upload stopped: ${it.localizedMessage ?: "Unknown error"}. Reconnect Google and use Resume upload; the saved session will be checked before any bytes are resent."
                        accessToken = ""
                    }
                    busy = false
                }
            },
            enabled = !busy && videoFile != null && title.isNotBlank() && accessToken.length >= 20,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (isEnglishUi) "Publish video" else "वीडियो प्रकाशित करें") }
        if (busy) LinearProgressIndicator(progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
        Text(status)
        if (publishedUrl.isNotBlank()) Text(publishedUrl)
        Text(if (isEnglishUi) "Publishing is a real external action. Choose privacy carefully; anyone can watch a public video." else "वीडियो प्रकाशित करना वास्तविक बाहरी कार्रवाई है। प्राइवेसी सोचकर चुनें; सार्वजनिक वीडियो कोई भी देख सकता है।")
    }
}
