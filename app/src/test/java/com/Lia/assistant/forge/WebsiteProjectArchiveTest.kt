package com.Lia.assistant.forge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class WebsiteProjectArchiveTest {
    private fun validHtml() = "<!doctype html><html><head><title>Demo</title></head><body>" +
        "<main>" + "Shraddha website ".repeat(120) + "</main></body></html>"

    @Test fun archiveContainsEntryPointReadmeAndManifest() {
        val output = ByteArrayOutputStream()
        WebsiteProjectArchive.write(validHtml(), output, "My Demo Site").getOrThrow()
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(setOf("index.html", "README.md", "project.json"), entries.keys)
        assertTrue(entries.getValue("index.html").contains("</html>"))
        assertTrue(entries.getValue("README.md").contains("static web server"))
        assertTrue(entries.getValue("project.json").contains("My-Demo-Site"))
    }

    @Test fun rejectsIncompleteOrOversizedWebsiteDocuments() {
        assertTrue(WebsiteProjectArchive.write("<html><body>short</body></html>", ByteArrayOutputStream()).isFailure)
        val tooLarge = "<html><body>" + "x".repeat(17 * 1024 * 1024) + "</body></html>"
        assertTrue(WebsiteProjectArchive.write(tooLarge, ByteArrayOutputStream()).isFailure)
    }
}
