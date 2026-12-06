package com.Lia.assistant.ui.screens.plugins

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import java.io.File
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
import android.widget.TextView
import android.widget.Toast

/** In-app browser for official library pages with user-confirmed, allowlisted downloads only. */
class OfficialLibraryDownloadActivity : Activity() {
    private lateinit var browser: WebView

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
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (File(downloads, fileName).exists()) {
            Toast.makeText(this, "इसी नाम की file पहले से मौजूद है। उसे हटाएँ/rename करें; पुरानी file overwrite नहीं होगी।", Toast.LENGTH_LONG).show()
            return
        }
        val available = runCatching { StatFs(downloads.absolutePath).availableBytes }.getOrDefault(0L)
        if (contentLength > 0L && available > 0L && contentLength > available) {
            Toast.makeText(this, "इस download के लिए पर्याप्त free storage नहीं है।", Toast.LENGTH_LONG).show()
            return
        }
        val sizeLabel = if (contentLength > 0L) formatBytes(contentLength) else "Publisher size not reported"
        val host = Uri.parse(url).host.orEmpty()
        AlertDialog.Builder(this)
            .setTitle("Download this library file?")
            .setMessage("$fileName\\nSize: $sizeLabel\\nOfficial host: $host\\n\\nFile Downloads folder में सेव होगी। पुरानी file overwrite नहीं होगी। SHRADDHA AI इसे install या execute नहीं करेगी।")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ -> enqueueDownload(url, fileName) }
            .show()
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

    private fun enqueueDownload(url: String, fileName: String) {
        runCatching {
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("Official library download")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(false)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            manager.enqueue(request)
        }.onSuccess {
            Toast.makeText(this, "Download शुरू हुआ। पूरा होने पर Downloads में मिलेगा।", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(this, "Download शुरू नहीं हो सका: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Android 13; retained for older devices")
    override fun onBackPressed() {
        if (::browser.isInitialized && browser.canGoBack()) browser.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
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
    }
}
