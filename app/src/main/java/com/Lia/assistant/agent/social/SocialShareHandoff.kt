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

    fun requestPublisher(files: List<File>) {
        pendingPaths = files.filter { it.isFile }.map { it.absolutePath }.take(SharedMediaPolicy.MAX_ITEMS)
        openPublisher = true
    }

    fun consumePublisherRequest() {
        openPublisher = false
    }

    fun consumeFiles(): List<File> {
        val files = pendingPaths.map(::File).filter { it.isFile }
        pendingPaths = emptyList()
        return files
    }
}
