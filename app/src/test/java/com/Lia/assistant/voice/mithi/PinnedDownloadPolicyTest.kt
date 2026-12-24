package com.Lia.assistant.voice.mithi

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedDownloadPolicyTest {
    @Test fun acceptsPinnedModelHostsOverStandardHttps() {
        listOf(
            "https://huggingface.co/Oomni/mithi-tiny/resolve/revision/config.json",
            "https://raw.githubusercontent.com/example/model/revision/model.bin",
            "https://cdn-lfs.huggingface.co/model.bin",
            "https://cas-bridge.xethub.hf.co/model.bin"
        ).forEach { url ->
            assertTrue(url, PinnedDownload.isAllowedDownloadUrl(url.toHttpUrl()))
        }
    }

    @Test fun rejectsUntrustedSchemesHostsAndPorts() {
        listOf(
            "http://huggingface.co/model.bin",
            "https://huggingface.co.evil.example/model.bin",
            "https://example.com/model.bin",
            "https://huggingface.co:8443/model.bin",
            "https://user@huggingface.co/model.bin",
            "https://huggingface.co:443@evil.example/model.bin"
        ).forEach { url ->
            assertFalse(url, PinnedDownload.isAllowedDownloadUrl(url.toHttpUrl()))
        }
    }
}
