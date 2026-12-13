package com.Lia.assistant.agent.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Process-local handoff from Android's share target into the in-app Social Publisher. */
object SocialShareHandoff {
    var openPublisher by mutableStateOf(false)
        private set
    var pendingPaths by mutableStateOf<List<String>>(emptyList())
        private set
    private var trustedInboxRootPath: String = ""

    fun requestPublisher(files: List<File>, inboxRoot: File) {
        trustedInboxRootPath = runCatching { inboxRoot.canonicalPath }.getOrDefault("")
        pendingPaths = files.asSequence()
            .filter { isTrustedInboxFile(it, trustedInboxRootPath) }
            .map { runCatching { it.canonicalPath }.getOrNull() ?: "" }
            .filter(String::isNotBlank)
            .distinct()
            .take(SharedMediaPolicy.MAX_ITEMS)
            .toList()
        openPublisher = pendingPaths.isNotEmpty()
    }

    fun consumePublisherRequest() {
        openPublisher = false
    }

    fun consumeFiles(): List<File> {
        val files = pendingPaths.mapNotNull { raw ->
            runCatching { File(raw).canonicalFile }.getOrNull()?.takeIf { isTrustedInboxFile(it, trustedInboxRootPath) }
        }
        pendingPaths = emptyList()
        trustedInboxRootPath = ""
        return files
    }

    private fun isTrustedInboxFile(file: File, trustedRootPath: String): Boolean = runCatching {
        if (trustedRootPath.isBlank()) return@runCatching false
        val canonicalRoot = File(trustedRootPath).canonicalFile
        val canonical = file.canonicalFile
        canonical.parentFile == canonicalRoot &&
            canonicalRoot.name == "SharedInbox" &&
            canonical.isFile &&
            canonical.name.startsWith("share_") &&
            canonical.length() in 1L..SharedMediaPolicy.MAX_FILE_BYTES &&
            canonical.extension.lowercase() in setOf("jpg", "png", "webp", "gif", "mp4", "webm", "mov")
    }.getOrDefault(false)
}
