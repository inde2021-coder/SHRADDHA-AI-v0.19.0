package com.Lia.assistant.ui.screens.plugins

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

/** In-app browser for official library pages with user-confirmed, allowlisted downloads only. */
class OfficialLibraryDownloadActivity : Activity() {
    private lateinit var browser: WebView
    @Volatile private var pendingDownloadUrl = ""
    @Volatile private var pendingDownloadName = ""
    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var activeDownloadThread: Thread? = null
    @Volatile private var cancelRequested = false
    private lateinit var downloadProgress: ProgressBar
    private lateinit var downloadStatus: TextView
    private lateinit var cancelDownloadButton: Button
    private lateinit var downloadPanelRef: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val pageTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Official library page" }
        if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(initialUrl)) {
            Toast.makeText(this, "यह official download host allowlist में नहीं है।", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(TextView(this).apply {
            text = pageTitle
            textSize = 16f
            setPadding(8, 12, 8, 12)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(Button(this).apply {
            text = "Back"
            setOnClickListener { if (browser.canGoBack()) browser.goBack() else finish() }
        })
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "Official page • Downloads require confirmation • Files are saved only; never auto-installed or executed"
            textSize = 11f
            setPadding(8, 4, 8, 8)
        })

        val downloadPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 4, 8, 8)
            visibility = android.view.View.GONE
        }
        downloadStatus = TextView(this).apply {
            text = "Download तैयार है"
            textSize = 12f
        }
        downloadProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
        }
        cancelDownloadButton = Button(this).apply {
            text = "CANCEL DOWNLOAD"
            isEnabled = false
            setOnClickListener { cancelActiveDownload() }
        }
        downloadPanel.addView(downloadStatus)
        downloadPanel.addView(downloadProgress, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        downloadPanel.addView(cancelDownloadButton)
        root.addView(downloadPanel)
        downloadPanelRef = downloadPanel

        browser = WebView(this)
        browser.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(target)) {
                    Toast.makeText(this@OfficialLibraryDownloadActivity, "बाहरी या non-HTTPS navigation रोक दिया गया।", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
            }
        }
        browser.setDownloadListener(DownloadListener { url, _userAgent, contentDisposition, mimeType, contentLength ->
            requestDownload(url, contentDisposition, mimeType, contentLength)
        })
        root.addView(browser, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        browser.loadUrl(initialUrl)
    }

    private fun requestDownload(url: String, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(url)) {
            Toast.makeText(this, "Download host allowlist में नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val suggested = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val fileName = OfficialLibraryDownloadPolicy.safeDownloadFileName(suggested)
        if (fileName == null) {
            Toast.makeText(this, "यह file type download allowlist में नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val sizeLabel = if (contentLength > 0L) formatBytes(contentLength) else "Publisher size not reported"
        if (!OfficialLibraryDownloadPolicy.isAllowedDownloadSize(contentLength)) {
            Toast.makeText(this, "File 100 MB की सुरक्षा सीमा से बड़ी है।", Toast.LENGTH_LONG).show()
            return
        }
        val host = Uri.parse(url).host.orEmpty()
        AlertDialog.Builder(this)
            .setTitle("Download this library file?")
            .setMessage("$fileName\\nSize: $sizeLabel\\nOfficial host: $host\\n\\nपहले Android file picker में save location चुनें। Redirect भी allowlisted HTTPS host पर ही स्वीकार होगा। File install या execute नहीं होगी।")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> chooseDownloadDestination(url, fileName) }
            .show()
    }

    private fun chooseDownloadDestination(url: String, fileName: String) {
        pendingDownloadUrl = url
        pendingDownloadName = fileName
        val mime = when (fileName.substringAfterLast('.', "").lowercase()) {
            "zip", "7z" -> "application/zip"
            "gz", "tgz", "tar", "xz" -> "application/gzip"
            "whl" -> "application/octet-stream"
            "aar", "jar" -> "application/java-archive"
            "json" -> "application/json"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
        val picker = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(android.content.Intent.EXTRA_TITLE, fileName)
            addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivityForResult(picker, REQUEST_CREATE_DOWNLOAD) }
            .onFailure { Toast.makeText(this, "Save location picker नहीं खुला: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Deprecated in Android 13; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CREATE_DOWNLOAD) return
        val uri = if (resultCode == RESULT_OK) data?.data else null
        val url = pendingDownloadUrl
        val name = pendingDownloadName
        pendingDownloadUrl = ""
        pendingDownloadName = ""
        if (uri == null || url.isBlank() || name.isBlank()) return
        downloadToUserUri(url, name, uri)
    }

    private fun downloadToUserUri(initialUrl: String, fileName: String, destination: Uri) {
        if (activeDownloadThread?.isAlive == true) {
            Toast.makeText(this, "एक download पहले से चल रहा है।", Toast.LENGTH_SHORT).show()
            return
        }
        cancelRequested = false
        downloadPanelRef.visibility = android.view.View.VISIBLE
        downloadProgress.isIndeterminate = true
        downloadProgress.progress = 0
        downloadStatus.text = "Download शुरू हो रहा है…"
        cancelDownloadButton.isEnabled = true
        val worker = Thread {
            var createdBytes = 0L
            var finalDigest = ""
            var finalUrl = initialUrl
            try {
                var current = URL(initialUrl)
                var redirects = 0
                while (true) {
                    if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(current.toString())) {
                        throw SecurityException("Redirect target official HTTPS allowlist में नहीं है।")
                    }
                    val connection = (current.openConnection() as? HttpURLConnection)
                        ?: error("Unsupported download connection.")
                    activeConnection = connection
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Accept", "application/octet-stream,*/*;q=0.8")
                    connection.setRequestProperty("User-Agent", "ShraddhaAI-Library-Center")
                    val response = connection.responseCode
                    if (response in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                            ?: error("Redirect में Location header नहीं है।")
                        val next = URL(current, location)
                        if (!OfficialLibraryDownloadPolicy.isAllowedRedirect(next.toString(), ++redirects)) error("Redirect limit या official HTTPS host policy असफल हुई।")
                        connection.disconnect()
                        activeConnection = null
                        current = next
                        continue
                    }
                    if (response != 200) error("Publisher server ने HTTP $response लौटाया।")
                    val declaredLength = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                    if (!OfficialLibraryDownloadPolicy.isAllowedDownloadSize(declaredLength)) error("Download 100 MB सीमा से बड़ी है।")
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            downloadProgress.isIndeterminate = declaredLength <= 0L
                            downloadStatus.text = if (declaredLength > 0L) {
                                "Downloading $fileName • 0% • ${formatBytes(declaredLength)}"
                            } else {
                                "Downloading $fileName • size not reported"
                            }
                        }
                    }
                    val digest = MessageDigest.getInstance("SHA-256")
                    contentResolver.openOutputStream(destination, "w").use { output ->
                        requireNotNull(output) { "चुनी हुई destination file में लिख नहीं सके।" }
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var lastUiUpdateBytes = 0L
                            try {
                                while (true) {
                                    if (cancelRequested || Thread.currentThread().isInterrupted) throw InterruptedException("Download cancelled.")
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count > OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES - createdBytes) {
                                        error("Download 100 MB सीमा पार कर गया।")
                                    }
                                    createdBytes += count.toLong()
                                    output.write(buffer, 0, count)
                                    digest.update(buffer, 0, count)
                                    if (createdBytes - lastUiUpdateBytes >= 256L * 1024L) {
                                        lastUiUpdateBytes = createdBytes
                                        updateDownloadProgress(createdBytes, declaredLength, fileName)
                                    }
                                }
                            } finally {
                                buffer.fill(0)
                            }
                        }
                        output.flush()
                    }
                    if (declaredLength >= 0L && createdBytes != declaredLength) {
                        error("Download size mismatch; partial file हटाई जाएगी।")
                    }
                    finalDigest = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                    finalUrl = current.toString()
                    connection.disconnect()
                    activeConnection = null
                    break
                }
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        updateDownloadProgress(createdBytes, createdBytes, fileName, complete = true)
                        downloadStatus.text = "Download complete • $fileName • ${formatBytes(createdBytes)}"
                        cancelDownloadButton.isEnabled = false
                        Toast.makeText(
                            this,
                            "Download पूरा: $fileName\\n$createdBytes bytes\\nSHA-256: $finalDigest\\nSource: ${Uri.parse(finalUrl).host}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (error: Exception) {
                runCatching { contentResolver.delete(destination, null, null) }
                val cancelled = cancelRequested || Thread.currentThread().isInterrupted || error is InterruptedException
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        downloadProgress.isIndeterminate = false
                        downloadStatus.text = if (cancelled) {
                            "Download cancelled • incomplete file cleanup requested"
                        } else {
                            "Download failed • incomplete file cleanup requested"
                        }
                        cancelDownloadButton.isEnabled = false
                        if (!cancelled) Toast.makeText(this, "Download विफल: ${error.message ?: "अज्ञात त्रुटि"}; अधूरी file हटाने की कोशिश की गई।", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                activeConnection?.disconnect()
                activeConnection = null
                activeDownloadThread = null
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) cancelDownloadButton.isEnabled = false
                }
            }
        }
        activeDownloadThread = worker
        worker.start()
    }

    private fun updateDownloadProgress(downloaded: Long, total: Long, fileName: String, complete: Boolean = false) {
        if (isFinishing || isDestroyed) return
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            downloadProgress.isIndeterminate = total <= 0L && !complete
            if (total > 0L || complete) {
                downloadProgress.progress = if (complete) 1000 else
                    ((downloaded.coerceAtMost(total) * 1000L) / total).toInt().coerceIn(0, 1000)
            }
            val percent = if (total > 0L) " • ${(downloaded * 100L / total).coerceIn(0L, 100L)}%" else ""
            val totalLabel = if (total > 0L) " / ${formatBytes(total)}" else ""
            if (!complete) downloadStatus.text =
                "Downloading $fileName • ${formatBytes(downloaded)}$totalLabel$percent"
        }
    }

    private fun cancelActiveDownload() {
        val worker = activeDownloadThread ?: return
        if (!worker.isAlive) return
        cancelRequested = true
        downloadStatus.text = "Download cancel हो रहा है…"
        cancelDownloadButton.isEnabled = false
        activeConnection?.disconnect()
        worker.interrupt()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[unit])
    }

    @Deprecated("Deprecated in Android 13; retained for older devices")
    override fun onBackPressed() {
        if (::browser.isInitialized && browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        cancelRequested = true
        activeDownloadThread?.interrupt()
        activeConnection?.disconnect()
        if (::browser.isInitialized) {
            browser.stopLoading()
            browser.loadUrl("about:blank")
            browser.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "official_library_url"
        const val EXTRA_TITLE = "official_library_title"
        private const val REQUEST_CREATE_DOWNLOAD = 73
    }
}
