package `in`.shraddha.ai.brain

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** User-driven portable encrypted backup. No background export, upload or cloud sync occurs. */
class PortableMemoryBackupActivity : AppCompatActivity() {
    private lateinit var passphrase: EditText
    private lateinit var status: TextView
    private var pendingArchive: ByteArray? = null
    private val repository by lazy { UnifiedMemoryRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "PORTABLE ENCRYPTED MEMORY BACKUP"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "यह backup केवल आपके चुने हुए local memory records का होगा। Password किसी server या AI को नहीं भेजा जाएगा। दूसरे device पर restore करने के लिए यही passphrase सुरक्षित रखें।"
            textSize = 14f
        })
        passphrase = EditText(this).apply {
            hint = "Backup passphrase (कम-से-कम 12 अक्षर)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(passphrase, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply { text = "कोई backup अभी नहीं बनाया गया।"; textSize = 14f }
        root.addView(status)
        root.addView(action("Create encrypted backup") { createBackup() })
        root.addView(action("Restore encrypted backup") { chooseArchive() })
        root.addView(action("Close") { finish() })
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun createBackup() {
        val editable = passphrase.text
        val secret = CharArray(editable?.length ?: 0)
        if (editable != null) {
            editable.getChars(0, editable.length, secret, 0)
            editable.clear()
        }
        if (secret.size < 12) {
            secret.fill('\u0000')
            status.text = "कम-से-कम 12 अक्षर का backup passphrase दें।"
            return
        }
        status.text = "Local memory records encrypt किए जा रहे हैं…"
        Thread {
            val result = try {
                runCatching {
                    val records = repository.exportLocalRecordsForBackup().getOrThrow()
                    PortableMemoryArchive.encrypt(records, secret)
                }
            } finally {
                secret.fill('\u0000')
            }
            val archive = result.getOrNull()
            if (Thread.currentThread().isInterrupted || isFinishing || isDestroyed) {
                archive?.fill(0)
                return@Thread
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    archive?.fill(0)
                    return@runOnUiThread
                }
                result.onSuccess { encryptedArchive ->
                    pendingArchive?.fill(0)
                    pendingArchive = encryptedArchive
                    status.text = "Encrypted backup तैयार है। Save location आप चुनें।"
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "shraddha-memory-backup.shraddha")
                    }, REQUEST_SAVE)
                }.onFailure { status.text = "Backup नहीं बना: ${it.message ?: "unknown error"}" }
            }
        }.apply { name = "Shraddha-MemoryBackupEncrypt" }.start()
    }

    private fun chooseArchive() {
        val editable = passphrase.text
        val secret = CharArray(editable?.length ?: 0)
        if (editable != null) {
            editable.getChars(0, editable.length, secret, 0)
            editable.clear()
        }
        if (secret.size < 12) {
            secret.fill('\u0000')
            status.text = "Restore passphrase कम-से-कम 12 अक्षर का होना चाहिए।"
            return
        }
        pendingPassphrase = secret
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }, REQUEST_OPEN)
    }

    private var pendingPassphrase: CharArray? = null

    @Deprecated("Legacy result API is retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) {
            if (requestCode == REQUEST_SAVE) {
                pendingArchive?.fill(0); pendingArchive = null
                status.text = "Backup save रद्द हुआ।"
            }
            if (requestCode == REQUEST_OPEN) {
                pendingPassphrase?.fill('\u0000'); pendingPassphrase = null
                status.text = "Restore रद्द हुआ।"
            }
            return
        }
        val uri = data.data!!
        if (requestCode == REQUEST_SAVE) {
            val archive = pendingArchive ?: run { status.text = "Backup data उपलब्ध नहीं।"; return }
            pendingArchive = null
            Thread {
                val result = try {
                    runCatching {
                        try {
                            contentResolver.openOutputStream(uri, "w")?.use { output ->
                                output.write(archive)
                                output.flush()
                            } ?: error("चुनी हुई जगह पर backup नहीं लिख सके।")
                        } catch (error: Exception) {
                            // A failed write must not leave a truncated file that looks like a valid backup.
                            runCatching {
                                if (android.os.Build.VERSION.SDK_INT >= 19) {
                                    android.provider.DocumentsContract.deleteDocument(contentResolver, uri)
                                } else {
                                    contentResolver.delete(uri, null, null)
                                }
                            }
                            throw error
                        }
                    }
                } finally {
                    archive.fill(0)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    status.text = result.fold({ "Encrypted backup चुनी हुई जगह पर save हो गया।" }, { "Save failed: ${it.message}" })
                }
            }.apply { name = "Shraddha-MemoryBackupSave" }.start()
        } else if (requestCode == REQUEST_OPEN) {
            val secret = pendingPassphrase ?: run { status.text = "Restore passphrase उपलब्ध नहीं।"; return }
            Thread {
                val result = try {
                    runCatching {
                        val bytes = contentResolver.openInputStream(uri)?.use { input ->
                            val buffer = ByteArray(8 * 1024)
                            val boundedArchive = ByteArray(MAX_ARCHIVE_BYTES)
                            var total = 0
                            try {
                                while (true) {
                                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Backup import cancelled.")
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    require(count <= MAX_ARCHIVE_BYTES - total) { "Backup file 4 MB से बड़ी है।" }
                                    System.arraycopy(buffer, 0, boundedArchive, total, count)
                                    total += count
                                }
                                boundedArchive.copyOf(total)
                            } finally {
                                buffer.fill(0)
                                boundedArchive.fill(0)
                            }
                        } ?: error("Backup file पढ़ नहीं सके।")
                        try { PortableMemoryArchive.decrypt(bytes, secret) } finally { bytes.fill(0) }
                    }
                } finally {
                    secret.fill('\u0000')
                    if (pendingPassphrase === secret) pendingPassphrase = null
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    result.onSuccess { records ->
                        AlertDialog.Builder(this)
                            .setTitle("Restore memory backup?")
                            .setMessage("${records.size} encrypted local memory records restore होंगे। मौजूदा local memory records replace होंगे; Firebase cloud data नहीं बदलेगा। पहले preview करें और पुष्टि दें।")
                            .setNegativeButton("Cancel") { _, _ -> status.text = "Restore रद्द हुआ।" }
                            .setPositiveButton("Restore") { _, _ ->
                                status.text = "Local memory restore हो रही है…"
                                Thread {
                                    val restored = repository.restoreLocalRecordsFromBackup(records)
                                    runOnUiThread {
                                        if (isFinishing || isDestroyed) return@runOnUiThread
                                        status.text = restored.fold({ "Encrypted backup के ${records.size} records local memory में restore हो गए।" }, { "Restore failed: ${it.message}" })
                                    }
                                }.apply { name = "Shraddha-MemoryBackupRestore" }.start()
                            }.show()
                    }.onFailure { status.text = "Backup verify/decrypt नहीं हुआ: ${it.message ?: "wrong passphrase or damaged file"}" }
                }
            }.apply { name = "Shraddha-MemoryBackupImport" }.start()
        }
    }

    private fun action(label: String, callback: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { callback() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun onDestroy() {
        pendingArchive?.fill(0)
        pendingPassphrase?.fill('\u0000')
        pendingArchive = null
        pendingPassphrase = null
        super.onDestroy()
    }

    companion object {
        private const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024
        private const val REQUEST_SAVE = 8101
        private const val REQUEST_OPEN = 8102
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
