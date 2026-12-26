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
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://opencv.org/releases/"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("http://github.com/org/project"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com.evil.example/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://user:pass@github.com/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com:8443/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com:/file.zip"))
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

    @Test fun savedDocumentUrisMustBeContentProviderUris() {
        assertTrue(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://com.android.externalstorage.documents/document/primary%3ADownload%2Fmodel.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("file:///sdcard/model.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("https://example.com/model.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content:///missing-authority"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://user@provider/document/1"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://provider:8080/document/1"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://provider:/document/1"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://provider/document/1?token=secret"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://provider/document/1#fragment"))
        assertFalse(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri("content://provider"))
    }

    @Test fun sha256MustBeExactly64HexCharacters() {
        assertTrue(OfficialLibraryDownloadPolicy.isValidSha256("a".repeat(64)))
        assertTrue(OfficialLibraryDownloadPolicy.isValidSha256("0123456789abcdef".repeat(4)))
        assertFalse(OfficialLibraryDownloadPolicy.isValidSha256("a".repeat(63)))
        assertFalse(OfficialLibraryDownloadPolicy.isValidSha256("g".repeat(64)))
    }

    @Test fun downloadSizePolicyAllowsUnknownAndCapsKnownSize() {
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(-1L))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedDownloadSize(0L))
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
    @Test fun webViewResourcesMustUsePublicHttpsOrigins() {
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://cdn.jsdelivr.net/npm/example.js"))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://fonts.googleapis.com/css?family=Roboto"))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("data:image/png;base64,AAAA"))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("data:font/woff2;base64,AAAA"))
        assertTrue(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("blob:https://developers.google.com/abc"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("data:text/html;base64,PGgxPkV2aWw8L2gxPg=="))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("data:image/svg+xml;base64,PHN2Zy8+"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("blob:https://evil.example/abc"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("blob:https://printer.home.arpa/abc"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("http://cdn.jsdelivr.net/example.js"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://127.0.0.1/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://127.1/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://2130706433/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://0x7f000001/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://0177.0.0.1/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://metadata.google.internal/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://reverse.arpa/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://printer.local/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://cdn.jsdelivr.net:8443/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("https://cdn.jsdelivr.net:/resource"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl("file:///sdcard/secret"))
    }

    @Test fun officialPublisherUrlsRejectAmbiguousAuthoritiesAndHiddenControls() {
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com:/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com\u202E.evil/file.zip"))
        assertFalse(OfficialLibraryDownloadPolicy.isAllowedHttpsUrl("https://github.com/file.zip\u0000"))
    }


    @Test fun persistableDocumentGrantRequiresReadWriteAndPersistableFlags() {
        val read = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val persistable = android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        assertTrue(OfficialLibraryDownloadPolicy.hasRequiredPersistableDocumentGrant(read or write or persistable))
        assertFalse(OfficialLibraryDownloadPolicy.hasRequiredPersistableDocumentGrant(read or write))
        assertFalse(OfficialLibraryDownloadPolicy.hasRequiredPersistableDocumentGrant(read or persistable))
        assertFalse(OfficialLibraryDownloadPolicy.hasRequiredPersistableDocumentGrant(write or persistable))
    }

    @Test fun catalogItemIdsAreStableAndDistinctForLibraryNames() {
        assertEquals("google-ml-kit-text-recognition", OfficialLibraryDownloadPolicy.catalogItemId("Google ML Kit Text Recognition"))
        assertEquals("opencv", OfficialLibraryDownloadPolicy.catalogItemId("OpenCV"))
        assertEquals("opencv", OfficialLibraryDownloadPolicy.catalogItemId("  OpenCV  "))
        assertEquals(
            OfficialLibraryDownloadPolicy.catalogItemId("Google ML Kit Text Recognition"),
            OfficialLibraryDownloadPolicy.catalogItemId("Google ML Kit Text Recognition")
        )
        assertFalse(
            OfficialLibraryDownloadPolicy.catalogItemId("Google ML Kit Text Recognition") ==
                OfficialLibraryDownloadPolicy.catalogItemId("OpenCV")
        )
    }

}
