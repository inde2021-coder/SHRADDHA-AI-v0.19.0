package com.Lia.assistant.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActionExecutorTest {
    @Test
    fun pairedPcWorkspacePathsRejectTraversalAbsoluteDrivesAdsAndControls() {
        assertEquals("Documents/report.txt", ActionExecutor.safePairedPcRelativePath("Documents/report.txt"))
        assertEquals(".", ActionExecutor.safePairedPcRelativePath("", allowRoot = true))
        assertNull(ActionExecutor.safePairedPcRelativePath(""))
        assertNull(ActionExecutor.safePairedPcRelativePath("../outside.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("Documents/../outside.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("C:outside.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("C:/outside.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("\\\\server\\share\\file.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("notes.txt:secret"))
        assertNull(ActionExecutor.safePairedPcRelativePath("bad\\nname.txt"))
        assertNull(ActionExecutor.safePairedPcRelativePath("x".repeat(501)))
    }

    @Test
    fun pairedPcBrowserUrlsRequirePublicHttpsWithoutSecrets() {
        assertEquals("https://example.com/path", ActionExecutor.safePairedPcBrowserUrl("https://example.com/path"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("http://example.com"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://user:pass@example.com"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://localhost"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://device.local"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://192.168.1.2"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://example.com/?access_token=secret"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://example.com/?%61ccess_token=secret"))
        assertNull(ActionExecutor.safePairedPcBrowserUrl("https://example.com:8443"))
    }

    @Test
    fun pairedPcAppNamesAreBoundedAndPathFree() {
        assertEquals("Notepad", ActionExecutor.safePairedPcAppName("  Notepad  "))
        assertNull(ActionExecutor.safePairedPcAppName(""))
        assertNull(ActionExecutor.safePairedPcAppName("x".repeat(81)))
        assertNull(ActionExecutor.safePairedPcAppName("C:/Windows"))
        assertNull(ActionExecutor.safePairedPcAppName("..\\secret"))
        assertNull(ActionExecutor.safePairedPcAppName("Notepad\\u0000"))
    }
}
