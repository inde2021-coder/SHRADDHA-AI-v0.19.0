package com.Lia.assistant.ui.screens.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialLibraryDownloadPolicyTest {
    @Test fun allowsOnlyExactHttpsPublisherHosts() {
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com/org/project"))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://dl.google.com/model.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("http://github.com/org/project"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com.evil.example/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://user:pass@github.com/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com:8443/file.zip"))
    }

    @Test fun filenamePolicyRejectsUnapprovedAndPathLikeNames() {
        assertEquals("model.gguf", OfficialLibraryDownloadPolicy.safeDownloadFileName("model.gguf"))
        assertNull(OfficialLibraryDownloadPolicy.safeDownloadFileName("../model.sh"))
        assertEquals("tool.exe", OfficialLibraryDownloadPolicy.safeDownloadFileName("tool.exe"))
        assertNull(OfficialLibraryDownloadPolicy.safeDownloadFileName(".."))
    }
}
