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

    @Test fun redirectsMustRemainOnAllowlistedHttpsHostsAndWithinLimit() {
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedRedirect(
            "https://release-assets.githubusercontent.com/file.zip", 1
        ))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedRedirect(
            "https://evil.example/file.zip", 1
        ))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedRedirect(
            "http://github.com/file.zip", 1
        ))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedRedirect(
            "https://github.com/file.zip", OfficialLibraryDownloadPolicy.MAX_REDIRECTS + 1
        ))
    }

    @Test fun downloadSizePolicyAllowsUnknownAndCapsKnownSize() {
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(-1L))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(0L))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(100L * 1024L * 1024L))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(1536L * 1024L * 1024L))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES + 1L))
    }

    @Test fun rejectsHostSuffixSpoofingUnicodeAndNonStandardPorts() {
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com@evil.example/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com.evil.example/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://gіthub.com/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com:444/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("file:///sdcard/model.zip"))
    }

    @Test fun filenamePolicyBoundsLengthAndStripsControlCharacters() {
        assertEquals("MODEL.GGUF", OfficialLibraryDownloadPolicy.safeDownloadFileName("MODEL.GGUF"))
        assertNull(OfficialLibraryDownloadPolicy.safeDownloadFileName("x".repeat(121) + ".zip"))
        assertEquals("model.zip", OfficialLibraryDownloadPolicy.safeDownloadFileName("model\u0000.zip"))
    }

    @Test fun filenamePolicyRejectsUnapprovedAndPathLikeNames() {
        assertEquals("model.gguf", OfficialLibraryDownloadPolicy.safeDownloadFileName("model.gguf"))
        assertNull(OfficialLibraryDownloadPolicy.safeDownloadFileName("../model.sh"))
        assertEquals("tool.exe", OfficialLibraryDownloadPolicy.safeDownloadFileName("tool.exe"))
        assertNull(OfficialLibraryDownloadPolicy.safeDownloadFileName(".."))
    }
}
