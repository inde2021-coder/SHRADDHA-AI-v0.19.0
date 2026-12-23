package com.Lia.assistant.ui.screens.plugins

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.net.HttpURLConnection
import java.io.ByteArrayInputStream
import java.net.URL
import java.security.MessageDigest
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.CookieManager
import android.webkit.WebResourceResponse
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
    private var sourceLibraryId = ""
    private var sourceLibraryTitle = ""
    @Volatile private var pendingDownloadUrl = ""
    @Volatile private var pendingDownloadName = ""
    @Volatile private var activeConnection: HttpURLConnection? = null
    @Volatile private var activeDownloadThread: Thread? = null
    @Volatile private var cancelRequested = false
    @Volatile private var downloadFinalizing = false
    private lateinit var downloadProgress: ProgressBar
    private lateinit var downloadStatus: TextView
    private lateinit var cancelDownloadButton: Button
    private lateinit var downloadPanelRef: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingDownloadUrl = savedInstanceState?.getString(STATE_PENDING_DOWNLOAD_URL).orEmpty()
        pendingDownloadName = savedInstanceState?.getString(STATE_PENDING_DOWNLOAD_NAME).orEmpty()
        cleanupStaleStagedDownloads()
        val initialUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val showHistoryOnly = intent.getBooleanExtra(EXTRA_SHOW_HISTORY, false)
        val pageTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank {
            if (showHistoryOnly) "Library download history" else "Official library page"
        }
        sourceLibraryId = intent.getStringExtra(EXTRA_LIBRARY_ID).orEmpty()
        sourceLibraryTitle = pageTitle
        if (!showHistoryOnly && !OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(initialUrl)) {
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
            text = "DOWNLOAD HISTORY"
            setOnClickListener { showDownloadHistory() }
        })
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
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false)
        browser.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                val allowed = if (request.isForMainFrame) {
                    OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(url)
                } else {
                    OfficialLibraryDownloadPolicy.isAllowedWebViewResourceUrl(url)
                }
                if (!allowed) {
                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            @Deprecated("Deprecated in Android 7; retained for older WebView versions")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(url)) {
                    Toast.makeText(this@OfficialLibraryDownloadActivity, "बाहरी या non-HTTPS navigation रोक दिया गया।", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(target)) {
                    Toast.makeText(this@OfficialLibraryDownloadActivity, "बाहरी या non-HTTPS navigation रोक दिया गया।", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame && !isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@OfficialLibraryDownloadActivity,
                        "Official library page लोड नहीं हुआ: ${error.description}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                response: WebResourceResponse
            ) {
                super.onReceivedHttpError(view, request, response)
                if (request.isForMainFrame && response.statusCode >= 400 &&
                    !isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@OfficialLibraryDownloadActivity,
                        "Official page ने HTTP ${response.statusCode} लौटाया।",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(
                        this@OfficialLibraryDownloadActivity,
                        "सुरक्षित SSL connection नहीं बन पाया; page navigation रोक दी गई।",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        browser.setDownloadListener(DownloadListener { url, _userAgent, contentDisposition, mimeType, contentLength ->
            requestDownload(url, contentDisposition, mimeType, contentLength)
        })
        root.addView(browser, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        if (showHistoryOnly) {
            browser.visibility = android.view.View.GONE
            showDownloadHistory()
        } else {
            browser.loadUrl(initialUrl)
        }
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
            Toast.makeText(this, "File 2 GB की सुरक्षा सीमा से बड़ी है।", Toast.LENGTH_LONG).show()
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
            addFlags(
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        runCatching { startActivityForResult(picker, REQUEST_CREATE_DOWNLOAD) }
            .onFailure { Toast.makeText(this, "Save location picker नहीं खुला: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PENDING_DOWNLOAD_URL, pendingDownloadUrl)
        outState.putString(STATE_PENDING_DOWNLOAD_NAME, pendingDownloadName)
        super.onSaveInstanceState(outState)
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
        if (!OfficialLibraryDownloadPolicy.isAllowedHttpsUrl(url) ||
            OfficialLibraryDownloadPolicy.safeDownloadFileName(name) != name) {
            Toast.makeText(this, "Pending download details are invalid; choose the official file again.", Toast.LENGTH_LONG).show()
            return
        }
        if (!OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(uri.toString())) {
            Toast.makeText(this, "Android file picker ने सुरक्षित document URI नहीं दिया।", Toast.LENGTH_LONG).show()
            return
        }
        val requiredGrantFlags =
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val grantedFlags = data?.flags ?: 0
        val persistableFlag = android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        if ((grantedFlags and requiredGrantFlags) != requiredGrantFlags ||
            (grantedFlags and persistableFlag) == 0) {
            Toast.makeText(
                this,
                "चुने हुए storage provider ने स्थायी read/write permission नहीं दी। Download शुरू नहीं किया गया; कृपया दूसरा save location चुनें।",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        try {
            contentResolver.takePersistableUriPermission(uri, grantedFlags and requiredGrantFlags)
        } catch (error: Exception) {
            if (error is SecurityException || error is IllegalArgumentException) {
                Toast.makeText(
                    this,
                    "Storage permission सुरक्षित नहीं हो सकी। Download शुरू नहीं किया गया: ${error.message}",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            throw error
        }
        val persistedGrant = contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!persistedGrant) {
            Toast.makeText(
                this,
                "Storage provider की स्थायी permission की पुष्टि नहीं हुई। Download शुरू नहीं किया गया।",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        downloadToUserUri(url, name, uri)
    }

    private fun downloadToUserUri(initialUrl: String, fileName: String, destination: Uri) {
        if (activeDownloadThread?.isAlive == true) {
            // The picker grant was already persisted before this guard. Do not leak it
            // when a second download is rejected while another transfer is active.
            releaseGrantIfUnreferenced(destination)
            Toast.makeText(this, "एक download पहले से चल रहा है।", Toast.LENGTH_SHORT).show()
            return
        }
        cancelRequested = false
        downloadFinalizing = false
        downloadPanelRef.visibility = android.view.View.VISIBLE
        downloadProgress.isIndeterminate = true
        downloadProgress.progress = 0
        downloadStatus.text = "Download शुरू हो रहा है…"
        cancelDownloadButton.isEnabled = true
        val worker = Thread {
            var createdBytes = 0L
            var finalDigest = ""
            var finalUrl = initialUrl
            var stagedFile: java.io.File? = null
            var destinationWriteStarted = false
            var historySaved = false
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
                    connection.useCaches = false
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Accept", "application/octet-stream,*/*;q=0.8")
                    // Keep Content-Length and SHA-256 checks over the exact saved bytes.
                    connection.setRequestProperty("Accept-Encoding", "identity")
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
                    if (!OfficialLibraryDownloadPolicy.isAllowedDownloadSize(declaredLength)) error("Download 2 GB सीमा से बड़ी है।")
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
                    // Stage the network transfer privately first. A failed/cancelled network
                    // request must not truncate a document the user selected in the file picker.
                    val stage = java.io.File.createTempFile("shraddha-library-", ".part", cacheDir)
                    stagedFile = stage
                    java.io.FileOutputStream(stage).use { output ->
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var lastUiUpdateBytes = 0L
                            try {
                                while (true) {
                                    if (cancelRequested || Thread.currentThread().isInterrupted) throw InterruptedException("Download cancelled.")
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    if (count == 0) {
                                        val single = input.read()
                                        if (single < 0) break
                                        if (createdBytes >= OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES) {
                                            error("Download 2 GB सीमा पार कर गया।")
                                        }
                                        createdBytes++
                                        output.write(single)
                                        digest.update(single.toByte())
                                        continue
                                    }
                                    if (count > OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES - createdBytes) {
                                        error("Download 2 GB सीमा पार कर गया।")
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
                        output.fd.sync()
                    }
                    if (createdBytes <= 0L) error("Publisher ने खाली file भेजी; empty download स्वीकार नहीं है।")
                    if (declaredLength >= 0L && createdBytes != declaredLength) {
                        error("Download size mismatch; incomplete staged download discarded.")
                    }
                    if (cancelRequested || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("Download cancelled before integrity verification.")
                    }
                    finalDigest = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                    check(verifyStagedFile(stage, finalDigest, createdBytes)) {
                        "Staged download integrity verification failed; destination was not changed."
                    }
                    synchronized(this) {
                        if (cancelRequested || Thread.currentThread().isInterrupted) {
                            throw InterruptedException("Download cancelled before saving the verified file.")
                        }
                        // Once the verified file is being committed to SAF, the Cancel
                        // button is disabled; Activity destruction can still interrupt it.
                        downloadFinalizing = true
                    }
                    runOnUiThread { if (!isFinishing && !isDestroyed) cancelDownloadButton.isEnabled = false }
                    // Only after the complete staged file passes SHA-256 verification do we
                    // write to the user-selected Storage Access Framework destination.
                    destinationWriteStarted = true
                    contentResolver.openOutputStream(destination, "w").use { output ->
                        requireNotNull(output) { "चुनी हुई destination file में लिख नहीं सके।" }
                        stage.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            try {
                                while (true) {
                                    if (cancelRequested || Thread.currentThread().isInterrupted) {
                                        throw InterruptedException("Download cancelled while saving the verified file.")
                                    }
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                }
                            } finally {
                                buffer.fill(0)
                            }
                        }
                        output.flush()
                    }
                    check(verifyPersistedDocument(destination, finalDigest, createdBytes)) {
                        "Saved destination integrity verification failed; inspect the selected file."
                    }
                    if (cancelRequested || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("Download cancelled before history commit.")
                    }
                    finalUrl = current.toString()
                    historySaved = recordDownloadHistory(
                        fileName = fileName,
                        destination = destination,
                        bytes = createdBytes,
                        sha256 = finalDigest,
                        sourceHost = Uri.parse(finalUrl).host.orEmpty(),
                        libraryId = sourceLibraryId,
                        libraryTitle = sourceLibraryTitle
                    )
                    connection.disconnect()
                    activeConnection = null
                    break
                }
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        updateDownloadProgress(createdBytes, createdBytes, fileName, complete = true)
                        downloadStatus.text = if (historySaved) {
                            "Download complete • $fileName • ${formatBytes(createdBytes)}"
                        } else {
                            "Download complete; history could not be saved • $fileName"
                        }
                        cancelDownloadButton.isEnabled = false
                        val historyNotice = if (historySaved) "" else "\\nWarning: download history save नहीं हुई"
                        Toast.makeText(
                            this,
                            "Download पूरा: $fileName\\n$createdBytes bytes\\nSHA-256: $finalDigest\\nSource: ${Uri.parse(finalUrl).host}$historyNotice",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (error: Exception) {
                // ACTION_CREATE_DOCUMENT may have returned an existing document after the
                // user approved replacement. Never delete that URI on failure: it could
                // destroy the user's previous file. Report the partial destination instead.
                val cancelled = cancelRequested || Thread.currentThread().isInterrupted || error is InterruptedException
                val destinationNotice = if (destinationWriteStarted) {
                    "destination may contain partial data; check the saved file"
                } else {
                    "selected destination was not changed"
                }
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        downloadProgress.isIndeterminate = false
                        downloadStatus.text = if (cancelled) {
                            "Download cancelled • $destinationNotice"
                        } else {
                            "Download failed • $destinationNotice"
                        }
                        cancelDownloadButton.isEnabled = false
                        if (!cancelled) Toast.makeText(this, "Download विफल: ${error.message ?: "अज्ञात त्रुटि"}; $destinationNotice.", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                stagedFile?.let { runCatching { it.delete() } }
                // A SAF grant is retained only while a successful history entry references it.
                // Never delete or truncate the user's document during this cleanup.
                if (!historySaved) releaseGrantIfUnreferenced(destination)
                activeConnection?.disconnect()
                activeConnection = null
                activeDownloadThread = null
                downloadFinalizing = false
                if (!isFinishing && !isDestroyed) runOnUiThread {
                    if (!isFinishing && !isDestroyed) cancelDownloadButton.isEnabled = false
                }
            }
        }
        activeDownloadThread = worker
        worker.start()
    }

    /** Remove only abandoned private staging files left by a process death, never user documents. */
    private fun cleanupStaleStagedDownloads() {
        val staleBefore = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("shraddha-library-") &&
                file.name.endsWith(".part") && file.lastModified() < staleBefore) {
                runCatching { file.delete() }
            }
        }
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
        synchronized(this) {
            if (downloadFinalizing) return
            cancelRequested = true
        }
        downloadStatus.text = "Download cancel हो रहा है…"
        cancelDownloadButton.isEnabled = false
        activeConnection?.disconnect()
        worker.interrupt()
    }

    /** Rebuild a bounded display record instead of trusting arbitrary persisted JSON fields. */
    private fun sanitizeHistoryEntry(item: org.json.JSONObject): org.json.JSONObject? = runCatching {
        val name = item.optString("name")
        val uri = item.optString("uri")
        val bytes = item.optLong("bytes", -1L)
        require(OfficialLibraryDownloadPolicy.safeDownloadFileName(name) == name)
        require(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(uri))
        require(bytes in 1L..OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES)
        val storedDigest = item.optString("sha256")
        val digest = storedDigest.takeIf { OfficialLibraryDownloadPolicy.isValidSha256(it) }.orEmpty()
        val rawLibraryId = item.optString("libraryId")
        val libraryId = rawLibraryId.takeIf { it.length <= 128 && isSafeHistoryText(it, 128) }.orEmpty()
        val rawLibraryTitle = item.optString("libraryTitle")
        val libraryTitle = rawLibraryTitle.takeIf { it.length <= 120 && isSafeHistoryText(it, 120) }.orEmpty()
        val rawHost = item.optString("host")
        val host = rawHost.takeIf {
            it.length in 1..253 && it.matches(Regex("[A-Za-z0-9.-]+")) &&
                !it.startsWith('.') && !it.endsWith('.') && !it.contains("..")
        }.orEmpty()
        val completedAt = item.optLong("completedAt").takeIf { it > 0L } ?: 0L
        org.json.JSONObject().apply {
            put("name", name)
            put("uri", uri)
            put("bytes", bytes)
            put("sha256", digest)
            put("integrityVerified", item.optBoolean("integrityVerified", false) && digest.isNotBlank())
            put("host", host)
            if (libraryId.isNotBlank()) put("libraryId", libraryId)
            if (libraryTitle.isNotBlank()) put("libraryTitle", libraryTitle)
            put("completedAt", completedAt)
        }
    }.getOrNull()

    private fun isSafeHistoryText(value: String, maxLength: Int): Boolean =
        value.length <= maxLength && value.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }

    private fun recordDownloadHistory(
        fileName: String,
        destination: Uri,
        bytes: Long,
        sha256: String,
        sourceHost: String,
        libraryId: String,
        libraryTitle: String
    ): Boolean {
        return runCatching {
            require(OfficialLibraryDownloadPolicy.safeDownloadFileName(fileName) == fileName) {
                "History file name is invalid."
            }
            require(OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(destination.toString())) {
                "History destination URI is not a safe Android document URI."
            }
            require(bytes in 1L..OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES)
            require(OfficialLibraryDownloadPolicy.isValidSha256(sha256)) { "History SHA-256 is invalid." }
            require(isSafeHistoryText(libraryId, 128) && isSafeHistoryText(libraryTitle, 120))
            require(sourceHost.length in 1..253 && sourceHost.matches(Regex("[A-Za-z0-9.-]+")) &&
                !sourceHost.startsWith('.') && !sourceHost.endsWith('.') && !sourceHost.contains(".."))
            val prefs = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
            val rawPrevious = prefs.getString(HISTORY_KEY, "[]").orEmpty()
            require(rawPrevious.length <= MAX_HISTORY_JSON_CHARS) {
                "History is oversized; refusing to replace data that cannot be fully backed up."
            }
            val previous = runCatching {
                org.json.JSONArray(rawPrevious)
            }.getOrElse { error ->
                android.util.Log.w("ShraddhaLibrary", "Corrupt history preserved before recovery", error)
                check(prefs.edit().putString(HISTORY_BACKUP_KEY, rawPrevious).commit()) {
                    "Corrupt history backup could not be preserved; refusing to overwrite it."
                }
                org.json.JSONArray()
            }
            val updated = org.json.JSONArray()
            updated.put(org.json.JSONObject().apply {
                put("name", fileName)
                put("uri", destination.toString())
                if (libraryId.isNotBlank()) {
                    put("libraryId", libraryId)
                    put("libraryTitle", libraryTitle)
                }
                put("bytes", bytes)
                put("sha256", sha256)
                put("integrityVerified", true)
                put("host", sourceHost)
                put("completedAt", System.currentTimeMillis())
            })
            var retained = 0
            for (index in 0 until previous.length()) {
                if (retained >= MAX_HISTORY_ITEMS - 1) break
                val item = previous.optJSONObject(index) ?: continue
                val safeItem = sanitizeHistoryEntry(item) ?: continue
                updated.put(safeItem)
                retained++
            }
            check(prefs.edit().putString(HISTORY_KEY, updated.toString()).commit()) {
                "Download history save नहीं हो सकी।"
            }
            true
        }.onFailure {
            android.util.Log.w("ShraddhaLibrary", "Could not persist download history", it)
        }.getOrDefault(false)
    }

    private fun showDownloadHistory() {
        val entries = runCatching {
            val raw = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).getString(HISTORY_KEY, "[]").orEmpty()
            require(raw.length <= MAX_HISTORY_JSON_CHARS) { "Download history exceeds the safe read limit." }
            org.json.JSONArray(raw)
        }.getOrElse {
            Toast.makeText(this, "Download history पढ़ी नहीं जा सकी।", Toast.LENGTH_SHORT).show()
            return
        }
        if (entries.length() == 0) {
            AlertDialog.Builder(this)
                .setTitle("Download history")
                .setMessage("अभी तक कोई सफल library download नहीं है।")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val historyItems = (0 until entries.length().coerceAtMost(MAX_HISTORY_ITEMS)).mapNotNull { index ->
            entries.optJSONObject(index)?.let(::sanitizeHistoryEntry)
        }
        if (historyItems.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Download history")
                .setMessage("History में कोई valid saved document entry नहीं है।")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val labels = Array(historyItems.size) { index ->
            val item = historyItems[index]
            val completedAt = item.optLong("completedAt")
            val date = if (completedAt > 0L) {
                java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(completedAt))
            } else {
                "Unknown date"
            }
            val library = item.optString("libraryTitle").ifBlank { "Unlinked / older download" }
            val storedDigest = item.optString("sha256")
            val digest = storedDigest.takeIf { OfficialLibraryDownloadPolicy.isValidSha256(it) }
                ?: "SHA-256 unavailable or invalid"
            val integrity = if (item.optBoolean("integrityVerified", false) &&
                OfficialLibraryDownloadPolicy.isValidSha256(storedDigest)) {
                "Verified at download time"
            } else {
                "Not verified (legacy or invalid history entry)"
            }
            val name = item.optString("name").ifBlank { "Unknown file" }
            "$name • ${formatBytes(item.optLong("bytes"))}\n$library • $date\n$integrity • SHA-256: ${digest.take(16)}… • ${item.optString("host")}"
        }
        AlertDialog.Builder(this)
            .setTitle("DOWNLOAD HISTORY • ${historyItems.size}")
            .setItems(labels) { _, which ->
                val item = historyItems.getOrNull(which) ?: return@setItems
                val uriText = item.optString("uri")
                val uri = Uri.parse(uriText)
                AlertDialog.Builder(this)
                    .setTitle(item.optString("name").ifBlank { "Downloaded file" })
                    .setItems(arrayOf("Open downloaded file", "Share downloaded file", "Remove from history")) { _, action ->
                        when (action) {
                            0 -> runCatching {
                                val mimeType = contentResolver.getType(uri) ?: "*/*"
                                val open = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, mimeType)
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(android.content.Intent.createChooser(open, "Open downloaded file"))
                            }.onFailure { error ->
                                val message = when (error) {
                                    is SecurityException -> "इस file की storage permission उपलब्ध नहीं है। History से entry हटाकर file दोबारा download करें।"
                                    is android.content.ActivityNotFoundException -> "इस file type को खोलने वाला app नहीं मिला।"
                                    else -> "File उपलब्ध नहीं है या उसे खोला नहीं जा सका।"
                                }
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                            }
                            1 -> runCatching {
                                val mimeType = contentResolver.getType(uri) ?: "*/*"
                                val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = mimeType
                                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                    clipData = android.content.ClipData.newUri(contentResolver, item.optString("name"), uri)
                                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(android.content.Intent.createChooser(share, "Share downloaded file"))
                            }.onFailure {
                                Toast.makeText(this, "File share नहीं हो सकी। Storage permission और उपलब्धता जाँचें।", Toast.LENGTH_LONG).show()
                            }
                            2 -> removeDownloadHistoryEntry(uriText)
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .setNeutralButton("Clear history") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Clear download history?")
                    .setMessage("इससे केवल SHRADDHA AI की history हटेगी। Download की गई files delete नहीं होंगी।")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        val prefs = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                        val historyUris = runCatching {
                            val raw = prefs.getString(HISTORY_KEY, "[]").orEmpty()
                            require(raw.length <= MAX_HISTORY_JSON_CHARS)
                            val entries = org.json.JSONArray(raw)
                            (0 until entries.length()).mapNotNull { index ->
                                val item = entries.optJSONObject(index) ?: return@mapNotNull null
                                item.optString("uri").takeIf {
                                    OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(it)
                                }
                            }.toSet()
                        }.getOrDefault(emptySet())
                        val cleared = prefs.edit()
                            .remove(HISTORY_KEY)
                            .remove(HISTORY_BACKUP_KEY)
                            .commit()
                        if (cleared) {
                            releaseUnusedHistoryGrants(historyUris, org.json.JSONArray())
                            Toast.makeText(this, "Download history साफ़ कर दी गई। Download की गई files सुरक्षित हैं।", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "History साफ़ नहीं हो सकी। कृपया दोबारा कोशिश करें।", Toast.LENGTH_LONG).show()
                        }
                    }
                    .show()
            }
            .show()
    }

    /** Remove one history record only; never delete the user-selected document. */
    private fun removeDownloadHistoryEntry(uriText: String) {
        if (!OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(uriText)) {
            Toast.makeText(this, "History entry सुरक्षित नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val prefs = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
        val raw = prefs.getString(HISTORY_KEY, "[]").orEmpty()
        val result = runCatching {
            require(raw.length <= MAX_HISTORY_JSON_CHARS)
            val current = org.json.JSONArray(raw)
            val updated = org.json.JSONArray()
            var removed = false
            for (index in 0 until current.length()) {
                val item = current.optJSONObject(index) ?: continue
                if (!removed && item.optString("uri") == uriText) {
                    removed = true
                } else {
                    sanitizeHistoryEntry(item)?.let(updated::put)
                }
            }
            require(removed) { "History entry no longer exists." }
            check(prefs.edit().putString(HISTORY_KEY, updated.toString()).commit()) {
                "History update could not be saved."
            }
            releaseUnusedHistoryGrants(setOf(uriText), updated)
            true
        }.getOrDefault(false)
        Toast.makeText(
            this,
            if (result) "Entry history से हटाई गई। Download की गई file सुरक्षित है।"
            else "History entry नहीं हटाई जा सकी। दोबारा कोशिश करें।",
            if (result) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
        ).show()
    }

    /**
     * Release a just-created SAF grant when the download did not produce a history entry.
     * If history cannot be read safely, retain the grant rather than risk invalidating a
     * document that may still be referenced by a valid saved entry.
     */
    private fun releaseGrantIfUnreferenced(uri: Uri) {
        val raw = runCatching {
            getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE).getString(HISTORY_KEY, "[]").orEmpty()
        }.getOrNull() ?: return
        val remaining = runCatching {
            require(raw.length <= MAX_HISTORY_JSON_CHARS)
            org.json.JSONArray(raw)
        }.getOrNull() ?: return
        val uriText = uri.toString()
        val stillReferenced = (0 until remaining.length()).any { index ->
            remaining.optJSONObject(index)?.optString("uri") == uriText
        }
        if (!stillReferenced) releaseUnusedHistoryGrants(setOf(uriText), remaining)
    }

    /**
     * Drop only this app's persisted SAF grant after its last history reference is gone.
     * The user-selected document is never deleted or modified by history cleanup.
     */
    private fun releaseUnusedHistoryGrants(candidateUris: Set<String>, remainingHistory: org.json.JSONArray) {
        val stillReferenced = (0 until remainingHistory.length()).mapNotNull { index ->
            remainingHistory.optJSONObject(index)?.optString("uri")
        }.toSet()
        candidateUris.filter { it !in stillReferenced }.forEach { rawUri ->
            if (!OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(rawUri)) return@forEach
            val uri = Uri.parse(rawUri)
            val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
                ?: return@forEach
            var flags = 0
            if (grant.isReadPermission) flags = flags or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (grant.isWritePermission) flags = flags or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (flags != 0) {
                runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
                    .onFailure {
                        android.util.Log.w("ShraddhaLibrary", "Unable to release an unused Library SAF grant", it)
                    }
            }
        }
    }

    /** Independently hashes the persisted document and checks its exact byte length. */
    private fun verifyStagedFile(file: java.io.File, expectedSha256: String, expectedBytes: Long): Boolean {
        if (!file.isFile || file.length() != expectedBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        var actualBytes = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    if (cancelRequested || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("Download cancelled during staged-file verification.")
                    }
                    val count = input.read(buffer)
                    if (count < 0) break
                    actualBytes += count.toLong()
                    if (actualBytes > expectedBytes) return false
                    digest.update(buffer, 0, count)
                }
            } finally {
                buffer.fill(0)
            }
        }
        val actualDigest = digest.digest().joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return actualBytes == expectedBytes && actualDigest.equals(expectedSha256, ignoreCase = true)
    }

    private fun verifyPersistedDocument(uri: Uri, expectedSha256: String, expectedBytes: Long): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        var actualBytes = 0L
        val stream = contentResolver.openInputStream(uri)
            ?: error("Saved document could not be reopened for integrity verification.")
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (cancelRequested || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("Download cancelled during integrity verification.")
                    }
                    if (count < 0) break
                    if (count == 0) {
                        val single = input.read()
                        if (single < 0) break
                        actualBytes++
                        if (actualBytes > OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES) {
                            throw IllegalStateException("Saved document exceeds the download size limit.")
                        }
                        digest.update(single.toByte())
                        continue
                    }
                    actualBytes += count.toLong()
                    if (actualBytes > OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES) {
                        throw IllegalStateException("Saved document exceeds the download size limit.")
                    }
                    digest.update(buffer, 0, count)
                }
            } finally {
                buffer.fill(0)
            }
        }
        val actualSha256 = digest.digest().joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return actualBytes == expectedBytes && actualSha256.equals(expectedSha256, ignoreCase = true)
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
        // A verified file is committed to the user-selected document as one finalization
        // phase. Do not interrupt that copy midway when Android destroys the Activity
        // (for example, during rotation); otherwise a valid staged download could leave a
        // truncated destination. Before finalization, cancellation remains immediate.
        val finalizing = synchronized(this) { downloadFinalizing }
        if (!finalizing) {
            cancelRequested = true
            activeDownloadThread?.interrupt()
            activeConnection?.disconnect()
        }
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
        const val EXTRA_LIBRARY_ID = "official_library_id"
        const val EXTRA_SHOW_HISTORY = "official_library_show_history"
        private const val REQUEST_CREATE_DOWNLOAD = 73
        private const val STATE_PENDING_DOWNLOAD_URL = "official_library_pending_download_url"
        private const val STATE_PENDING_DOWNLOAD_NAME = "official_library_pending_download_name"
        private const val HISTORY_PREFS = "official_library_download_history"
        private const val HISTORY_KEY = "completed_downloads"
        private const val MAX_HISTORY_ITEMS = 50
        private const val MAX_HISTORY_JSON_CHARS = 256 * 1024
        private const val HISTORY_BACKUP_KEY = "completed_downloads_corrupt_backup"
        /** Download-only status; legacy entries without IDs are never guessed by filename. */
        fun libraryDownloadState(context: android.content.Context, libraryId: String): String {
            if (libraryId.isBlank()) return "Not downloaded in SHRADDHA AI"
            val entries = runCatching {
                val raw = context.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE)
                    .getString(HISTORY_KEY, "[]").orEmpty()
                require(raw.length <= MAX_HISTORY_JSON_CHARS) { "Download history exceeds the safe read limit." }
                org.json.JSONArray(raw)
            }.getOrNull() ?: return "Download history unavailable"
            var matchingHistoryFound = false
            for (index in 0 until entries.length().coerceAtMost(MAX_HISTORY_ITEMS)) {
                val item = entries.optJSONObject(index) ?: continue
                val storedLibraryId = item.optString("libraryId")
                if (storedLibraryId != libraryId || storedLibraryId.length > 128 ||
                    storedLibraryId.any { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }) {
                    continue
                }
                matchingHistoryFound = true
                val savedUri = item.optString("uri")
                if (!OfficialLibraryDownloadPolicy.isSafeSavedDocumentUri(savedUri)) continue
                val rawFileName = item.optString("name")
                val safeFileName = OfficialLibraryDownloadPolicy.safeDownloadFileName(rawFileName)
                    ?.takeIf { it == rawFileName } ?: continue
                // A history record is not proof that the user-selected document still
                // exists or that this app still has provider access. Check the descriptor
                // before reporting a current downloaded state. The caller performs this
                // provider lookup on Dispatchers.IO, never on the Compose main thread.
                val documentAvailable = runCatching {
                    context.contentResolver.openFileDescriptor(Uri.parse(savedUri), "r")
                        ?.use { true } ?: false
                }.getOrDefault(false)
                if (!documentAvailable) continue
                val bytes = item.optLong("bytes")
                if (bytes !in 1L..OfficialLibraryDownloadPolicy.MAX_DOWNLOAD_BYTES) continue
                val size = String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
                val digestValid = OfficialLibraryDownloadPolicy.isValidSha256(item.optString("sha256"))
                return if (item.optBoolean("integrityVerified", false) && digestValid) {
                    "Downloaded • $safeFileName • $size • SHA-256 verified at save time"
                } else {
                    "Downloaded • $safeFileName • $size • integrity not verified"
                }
            }
            return if (matchingHistoryFound) {
                "History found • saved file unavailable; check storage access or choose the file again"
            } else {
                "Not downloaded in SHRADDHA AI"
            }
        }
    }
}
