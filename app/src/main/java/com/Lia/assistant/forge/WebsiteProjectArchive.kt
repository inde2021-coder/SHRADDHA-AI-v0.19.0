package com.Lia.assistant.forge

import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Packages a validated generated site into a portable, static-hosting-ready project archive. */
object WebsiteProjectArchive {
    private const val MAX_HTML_BYTES = 16 * 1024 * 1024

    fun write(html: String, output: OutputStream, projectName: String = "shraddha-website"): Result<Unit> = runCatching {
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= MAX_HTML_BYTES) { "Website HTML must be between 1 byte and 16 MiB." }
        ForgeHtml.validateDocument(html).getOrThrow()
        val safeName = projectName.trim().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').take(48)
        require(safeName.isNotBlank()) { "Project name is invalid." }
        ZipOutputStream(output.buffered()).use { zip ->
            add(zip, "index.html", bytes)
            add(zip, "README.md", """
                # $safeName

                Generated with Shraddha AI Website Forge.

                ## Run locally
                Open `index.html` in a modern browser or serve this folder with any static web server.

                ## Deploy
                Upload the contents of this archive to a static hosting provider. Review the HTML and any external CDN dependencies before publishing.

                This archive contains the generated static site only. It is not an Android APK or a signed Play Store package.
            """.trimIndent().toByteArray(StandardCharsets.UTF_8))
            add(zip, "project.json", JSONObject()
                .put("name", safeName)
                .put("format", "shraddha-static-site-v1")
                .put("entry", "index.html")
                .put("createdBy", "Shraddha AI Website Forge")
                .toString(2).toByteArray(StandardCharsets.UTF_8))
            zip.finish()
        }
    }

    private fun add(zip: ZipOutputStream, name: String, content: ByteArray) {
        require(name in setOf("index.html", "README.md", "project.json")) { "Archive entry is not allowlisted." }
        zip.putNextEntry(ZipEntry(name).apply { time = 0L })
        zip.write(content)
        zip.closeEntry()
    }
}
