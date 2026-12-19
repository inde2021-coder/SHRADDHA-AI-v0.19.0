package com.Lia.assistant.ui.screens.social

import android.app.Activity
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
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
    var status by remember { mutableStateOf("Select a video. Upload uses your own Google OAuth authorization.") }
    var publishedUrl by remember { mutableStateOf("") }

    BackHandler(enabled = busy) {
        status = "A YouTube transfer is active. Wait for the current upload step to finish before leaving this screen."
    }
    DisposableEffect(Unit) {
        onDispose { accessToken = "" }
    }

    LaunchedEffect(Unit) {
        val recoveryResult = recovery.load()
        if (recoveryResult.isFailure) {
            status = "Saved YouTube recovery data could not be read. Check YouTube Studio before starting another upload."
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
                    status = "An interrupted YouTube upload was recovered. Reconnect Google, then resume safely."
                } else {
                    status = "A saved YouTube upload session exists, but its original video file is missing or changed. Check YouTube Studio before starting a new upload."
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
                status = if (accessToken.length >= 20) "Google account authorized for YouTube uploads." else "Google returned no usable upload access token."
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
                        val declaredSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                        require(declaredSize == -1L || declaredSize in 1L..(20L * 1024L * 1024L * 1024L)) {
                            "Video must be between 1 byte and 20 GiB."
                        }
                        val source = context.contentResolver.openInputStream(uri) ?: error("Cannot read selected video.")
                        val target = File.createTempFile("shraddha_youtube_", ".video", context.filesDir)
                        try {
                            source.use { input ->
                                target.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    try {
                                        var total = 0L
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            if (count == 0) {
                                                val single = input.read()
                                                if (single < 0) break
                                                total++
                                                require(total <= 20L * 1024L * 1024L * 1024L) { "Video exceeds the 20 GiB safety limit." }
                                                output.write(single)
                                                continue
                                            }
                                            total += count
                                            require(total <= 20L * 1024L * 1024L * 1024L) { "Video exceeds the 20 GiB safety limit." }
                                            output.write(buffer, 0, count)
                                        }
                                    } finally {
                                        buffer.fill(0)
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
                result.onSuccess { imported ->
                    val cleanup = runCatching {
                        val existing = recovery.load().getOrThrow()
                        if (existing != null) check(recovery.clear(deleteVideo = true)) {
                            "The saved upload recovery record could not be cleared."
                        }
                    }
                    if (cleanup.isFailure) {
                        imported.first.delete()
                        status = "The previous YouTube recovery session could not be safely cleared. Its original video was preserved; check YouTube Studio before replacing it."
                    } else {
                        pendingUpload = null
                        videoFile?.delete()
                        videoFile = imported.first
                        mimeType = imported.second
                        status = "Video ready: ${imported.first.length() / (1024 * 1024)} MB • ${imported.second}"
                    }
                }.onFailure { status = "Video import failed: ${it.localizedMessage ?: "Unknown error"}" }
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }, enabled = !busy) { Text("Back") }
            Text(
                "YouTube Publishing",
                modifier = Modifier.weight(1f).padding(top = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("YouTube Data API v3 • resumable upload")
        Text("Google OAuth scope required: https://www.googleapis.com/auth/youtube.upload. Access token is used only in memory and is not saved.")
        Button(onClick = { chooseVideo.launch(arrayOf("video/mp4", "video/webm", "video/quicktime")) }, enabled = !busy) {
            Text(if (videoFile == null) "Choose video" else "Replace video")
        }
        videoFile?.let { Text("Selected: ${it.length() / (1024 * 1024)} MB") }
        OutlinedTextField(value = title, onValueChange = { title = it.take(100) }, label = { Text("Video title") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        OutlinedTextField(value = description, onValueChange = { description = it.take(5000) }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth(), minLines = 3, enabled = !busy)
        OutlinedTextField(value = tags, onValueChange = { tags = it.take(500) }, label = { Text("Tags (comma separated)") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
        Text("Privacy")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("private", "unlisted", "public").forEach { value ->
                if (privacy == value) Button(onClick = { privacy = value }, enabled = !busy) { Text(value.uppercase()) }
                else OutlinedButton(onClick = { privacy = value }, enabled = !busy) { Text(value.uppercase()) }
            }
        }
        Button(
            onClick = {
                status = "Requesting Google permission for YouTube uploads…"
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/youtube.upload")))
                    .build()
                Identity.getAuthorizationClient(context)
                    .authorize(request)
                    .addOnSuccessListener { authorization ->
                        if (authorization.hasResolution()) {
                            val pending = authorization.pendingIntent
                            if (pending == null) {
                                status = "Google requires authorization but did not provide a consent screen."
                            } else {
                                googleAuthorization.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                            }
                        } else {
                            accessToken = authorization.accessToken.orEmpty()
                            status = if (accessToken.length >= 20) "Google account authorized for YouTube uploads."
                                else "Google did not return an upload access token."
                        }
                    }
                    .addOnFailureListener { error ->
                        accessToken = ""
                        status = "Google authorization failed: ${error.localizedMessage ?: "check OAuth app configuration"}"
                    }
            },
            enabled = !busy
        ) { Text(if (accessToken.length >= 20) "REAUTHORIZE GOOGLE ACCOUNT" else "CONNECT GOOGLE ACCOUNT") }
        if (accessToken.length >= 20) {
            Text("Google upload permission granted for this screen session.")
            OutlinedButton(onClick = { accessToken = ""; status = "Google account disconnected from this screen." }, enabled = !busy) {
                Text("Disconnect Google")
            }
        } else {
            Text("Google account permission is requested securely when you connect. The access token stays in memory only.")
        }
        if (pendingUpload != null) {
            OutlinedButton(
                onClick = {
                    val record = pendingUpload ?: return@OutlinedButton
                    val selected = recovery.pendingFile(record)
                    if (selected == null) {
                        status = "Original video is missing or changed. Check YouTube Studio before retrying."
                        return@OutlinedButton
                    }
                    if (accessToken.length < 20) {
                        status = "Reconnect your Google account before resuming."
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
                            val cleanup = runCatching { check(recovery.clear(deleteVideo = true)) }
                            pendingUpload = if (cleanup.isSuccess) null else pendingUpload
                            publishedUrl = it.watchUrl
                            status = if (cleanup.isSuccess) {
                                "Resumed upload completed. Verify processing in YouTube Studio."
                            } else {
                                "YouTube completed the upload, but local recovery cleanup failed. Do not resume or republish this session; verify the video in YouTube Studio."
                            }
                            if (cleanup.isSuccess) videoFile = null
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
            ) { Text("Resume interrupted upload") }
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
                        val cleanup = runCatching { check(recovery.clear(deleteVideo = true)) }
                        pendingUpload = if (cleanup.isSuccess) null else pendingUpload
                        publishedUrl = it.watchUrl
                        status = if (cleanup.isSuccess) {
                            "YouTube accepted the upload. Verify processing and visibility in YouTube Studio."
                        } else {
                            "YouTube accepted the upload, but local recovery cleanup failed. Do not retry this upload; verify it in YouTube Studio."
                        }
                        accessToken = ""
                        if (cleanup.isSuccess && videoFile == selected) videoFile = null
                    }.onFailure {
                        status = "Upload stopped: ${it.localizedMessage ?: "Unknown error"}. Reconnect Google and use Resume upload; the saved session will be checked before any bytes are resent."
                        accessToken = ""
                    }
                    busy = false
                }
            },
            enabled = !busy && pendingUpload == null && videoFile != null && title.isNotBlank() && accessToken.length >= 20,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Publish video") }
        if (busy) LinearProgressIndicator(progress = progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
        Text(status)
        if (publishedUrl.isNotBlank()) Text(publishedUrl)
        Text("Publishing is a real external action. Choose privacy carefully; Public videos can be seen by anyone.")
    }
}
