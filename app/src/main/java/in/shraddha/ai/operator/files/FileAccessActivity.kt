package `in`.shraddha.ai.operator.files

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.speech.RecognizerIntent
import android.graphics.Color
import android.widget.*
import android.provider.DocumentsContract
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences

/** User-granted Android file manager: search, open, copy and move through Storage Access Framework. */
class FileAccessActivity : Activity() {
    private val locator by lazy { DeviceFileLocator(this) }
    private lateinit var filename: EditText
    private lateinit var folder: EditText
    private lateinit var status: TextView
    private var selectedUri: android.net.Uri? = null
    private var selectedUris: List<android.net.Uri> = emptyList()
    private var selectedName = ""
    private var selectedMime = "*/*"
    private var pendingVoiceAction = ""
    private var pendingRenameName = ""
    private var pendingCreateFolderName = ""
    private var destinationTree: android.net.Uri? = null
    private var currentFolderTree: android.net.Uri? = null
    private var currentDocumentId = ""
    private val folderStack = mutableListOf<String>()
    @Volatile private var activeFileOperationThread: Thread? = null
    @Volatile private var sourceDeletionStarted = false
    private var pendingOpenFolderName = ""
    private var latestMatches = emptyList<DeviceFileLocator.LocatedFile>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentFolderTree = savedInstanceState?.getString("current_folder_tree")?.let(android.net.Uri::parse)
        destinationTree = savedInstanceState?.getString("destination_tree")?.let(android.net.Uri::parse)
        currentDocumentId = savedInstanceState?.getString("current_document_id").orEmpty()
        selectedUris = savedInstanceState?.getStringArrayList("selected_uris")
            ?.mapNotNull { raw -> runCatching { android.net.Uri.parse(raw) }.getOrNull() }.orEmpty()
        selectedUri = selectedUris.singleOrNull()
        selectedName = savedInstanceState?.getString("selected_name").orEmpty()
        selectedMime = savedInstanceState?.getString("selected_mime").orEmpty()
        folderStack.addAll(savedInstanceState?.getStringArrayList("folder_stack").orEmpty())
        val assistantName = NovaPreferences.getString(
            this, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.NAME
        ).trim().ifBlank { AssistantBrand.NAME }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpUi(24), dpUi(24), dpUi(24), dpUi(24)); setBackgroundColor(0xFF07131D.toInt()) }
        root.addView(TextView(this).apply { text = "$assistantName • FILE ACCESS"; textSize = 20f; setTextColor(Color.WHITE) })
        root.addView(TextView(this).apply { text = "AI केवल आपके द्वारा चुने गए फ़ोल्डर/Android media permission में फ़ाइलें खोजेगा।"; setTextColor(0xFF73DDE7.toInt()); setPadding(0, dpUi(8), 0, dpUi(14)) })
        root.addView(button("Media फ़ाइल permission माँगें") { requestMediaPermissions() })
        root.addView(button("फ़ोल्डर की अनुमति दें (एक बार)") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 41) })
        filename = field("उदाहरण: Rahul.jpg या invoice.pdf"); root.addView(filename)
        folder = field("वैकल्पिक फ़ोल्डर संकेत: Download"); root.addView(folder)
        root.addView(button("फ़ाइल खोजें") { search() })
        root.addView(button("🎙 आवाज़ से फ़ाइल खोजें") { startVoiceSearch() })
        root.addView(button("एक या कई फ़ाइलें चुनें (Open / Copy / Move / Share)") { chooseSourceFile() })
        root.addView(button("चुनी हुई फ़ाइल खोलें") { openSelected() })
        root.addView(button("Destination folder चुनें") { chooseDestination() })
        root.addView(button("खोला गया Folder / उसकी फ़ाइलें देखें") { listCurrentFolder() })
        root.addView(button("Parent Folder में जाएँ") { goToParentFolder() })
        root.addView(button("Destination में नया Folder बनाएँ") { createFolder() })
        root.addView(button("चुनी हुई फ़ाइलें Copy करें") { copyOrMove(false) })
        root.addView(button("चुनी हुई फ़ाइलें Move करें") { confirmMoveSelected() })
        root.addView(button("चल रही Copy / Move रोकें") { cancelFileOperation() })
        root.addView(button("फ़ाइल का नाम बदलें") { renameSelected() })
        root.addView(button("चुनी हुई फ़ाइलें Delete करें") { deleteSelected() })
        root.addView(button("चुनी हुई फ़ाइलें Share / Upload करें") { shareSelected() })
        status = TextView(this).apply { setTextColor(0xFFE6F5F7.toInt()); text = "फ़ाइल का पूरा नाम दें। समान नाम की कई फ़ाइलें हों तो सही फ़ाइल चुननी होगी।"; setPadding(0, dpUi(16), 0, dpUi(16)) }
        root.addView(status)
        root.addView(button("बंद करें") { finish() })
        val outer = ScrollView(this); outer.addView(root); setContentView(outer)
        // A voice-routed query is only prefilled and searched inside this user-granted file manager.
        // The user still chooses the exact match before any file action can run.
        intent.getStringExtra("voice_file_query")?.trim()?.takeIf {
            it.isNotBlank() && it.length <= 180 && !it.contains('/') &&
                !it.contains(92.toChar()) && it.none(Char::isISOControl)
        }?.let { query ->
            filename.setText(query)
            filename.post { if (!isFinishing && !isDestroyed) search() }
        }
    }
    @android.annotation.SuppressLint("WrongConstant")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (resultCode != RESULT_OK || data == null) {
            if (requestCode == 41 && pendingVoiceAction in setOf(
                    "COPY_DESTINATION", "MOVE_DESTINATION", "CREATE_FOLDER_DESTINATION", "OPEN_FOLDER_ROOT"
                )) {
                pendingVoiceAction = ""
                pendingCreateFolderName = ""
                pendingOpenFolderName = ""
                status.text = "Destination selection रद्द हुआ। कोई file/folder action नहीं किया गया।"
            }
            return
        }
        when (requestCode) {
            44 -> {
                val spoken = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
                val request = FileVoiceCommandParser.parse(spoken)
                if (request == null) {
                    status.text = "आवाज़ समझ नहीं आई। उदाहरण: खोजो invoice.pdf Download में; open folder Reports; rename invoice.pdf to old-invoice.pdf। कोई file action नहीं हुआ।"
                } else {
                    filename.setText(request.fileName)
                    folder.setText(request.folderHint)
                    pendingVoiceAction = request.action
                    if (request.action == "RENAME") pendingRenameName = request.newName
                    if (request.action == "CREATE_FOLDER") {
                        pendingCreateFolderName = request.fileName
                        status.text = "आवाज़ से नया Folder: ${request.fileName}"
                        runVoiceAction(request.action)
                    } else if (request.action == "OPEN_FOLDER") {
                        pendingVoiceAction = ""
                        pendingOpenFolderName = request.fileName
                        if (currentFolderTree == null) {
                            pendingVoiceAction = "OPEN_FOLDER_ROOT"
                            status.text = "पहले वह granted root folder चुनें जिसमें '${request.fileName}' मौजूद है।"
                            chooseDestination()
                        } else {
                            openChildFolder(request.fileName)
                            pendingOpenFolderName = ""
                        }
                    } else if (request.action == "PARENT_FOLDER") {
                        pendingVoiceAction = ""
                        goToParentFolder()
                    } else if (request.action == "LIST_FOLDER") {
                        pendingVoiceAction = ""
                        listCurrentFolder()
                    } else {
                        status.text = "आवाज़ से ${request.action}: ${request.fileName}" +
                            if (request.folderHint.isBlank()) "" else " • ${request.folderHint}"
                        search()
                    }
                }
            }
            41 -> data.data?.let { uri ->
                locator.rememberGrantedTree(uri, data.flags)
                destinationTree = uri
                currentFolderTree = uri
                currentDocumentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
                folderStack.clear()
                status.text = "Folder permission मिली और destination चुना गया।"
                when (pendingVoiceAction) {
                    "COPY_DESTINATION" -> { pendingVoiceAction = ""; copyOrMove(false) }
                    "MOVE_DESTINATION" -> { pendingVoiceAction = ""; confirmMoveSelected() }
                    "CREATE_FOLDER_DESTINATION" -> {
                        pendingVoiceAction = ""
                        createFolder(pendingCreateFolderName)
                        pendingCreateFolderName = ""
                    }
                    "OPEN_FOLDER_ROOT" -> {
                        pendingVoiceAction = ""
                        val requested = pendingOpenFolderName
                        pendingOpenFolderName = ""
                        openChildFolder(requested)
                    }
                }
            }
            43 -> {
                val picked = mutableListOf<android.net.Uri>()
                data.clipData?.let { clip ->
                    for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(picked::add)
                }
                data.data?.let { if (picked.isEmpty()) picked.add(it) }
                val unique = picked.distinct()
                if (unique.isEmpty()) {
                    status.text = "कोई file URI नहीं मिली।"
                    return
                }
                if (!FileSelectionPolicy.isAllowedCount(unique.size)) {
                    status.text = "एक बार में अधिकतम 10 फ़ाइलें चुनें। कोई action नहीं किया गया।"
                    return
                }
                val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                unique.forEach { uri -> runCatching { contentResolver.takePersistableUriPermission(uri, flags) } }
                selectedUris = unique
                selectedUri = unique.singleOrNull()
                selectedName = if (unique.size == 1) {
                    queryDisplayName(unique.single()) ?: unique.single().lastPathSegment?.substringAfterLast('/') ?: "selected_file"
                } else unique.size.toString() + " files selected"
                // A fresh picker selection replaces any previous file follow-up reference.
                // Keep only a single explicit selection; never let a multi-file batch
                // accidentally satisfy a later "same file" command.
                `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.clear(
                    `in`.shraddha.ai.operator.CommandReferenceType.FILE
                )
                if (unique.size == 1) {
                    `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.remember(
                        `in`.shraddha.ai.operator.CommandReferenceType.FILE,
                        unique.single().toString(),
                        selectedName
                    )
                }
                selectedMime = if (unique.size == 1) contentResolver.getType(unique.single()) ?: "*/*" else "*/*"
                filename.setText(selectedName)
                val selectedLabels = unique.map { queryDisplayName(it) ?: "Unknown file" }
                status.text = if (unique.size == 1) "फ़ाइल चुनी गई: " + selectedName
                    else unique.size.toString() + " फ़ाइलें चुनी गईं: " + selectedLabels.joinToString(" • ") +
                        " • Open/Rename single-file actions के लिए एक फ़ाइल चुनें; Copy/Move/Delete/Share multiple उपलब्ध हैं।"
            }
        }
    }

    private fun startVoiceSearch() {
        val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, NovaPreferences.getString(
                this@FileAccessActivity, NovaPreferences.Keys.LANGUAGE, "hi-IN"
            ))
            putExtra(RecognizerIntent.EXTRA_PROMPT, "उदाहरण: खोजो invoice.pdf Download में; खोलो invoice.pdf; open folder Reports; फ़ोल्डर खोलो Invoices; go to parent folder; list folder; delete invoice.pdf; rename invoice.pdf to old-invoice.pdf; copy invoice.pdf; मूव करो invoice.pdf; फ़ोल्डर बनाओ Invoices")
        }
        runCatching { startActivityForResult(speech, 44) }
            .onFailure { status.text = "Voice input उपलब्ध नहीं है। फ़ाइल का नाम manually लिखें।" }
    }

    private fun runVoiceAction(action: String) {
        when (action) {
            "SEARCH" -> status.text = "फ़ाइल मिली और चुनी गई: $selectedName"
            "CREATE_FOLDER" -> {
                if (destinationTree == null) {
                    pendingVoiceAction = "CREATE_FOLDER_DESTINATION"
                    status.text = "नया Folder बनाने के लिए destination folder चुनें।"
                    chooseDestination()
                } else {
                    pendingVoiceAction = ""
                    createFolder(pendingCreateFolderName)
                    pendingCreateFolderName = ""
                }
            }
            "OPEN" -> openSelected()
            "OPEN_FOLDER" -> {
                val requested = filename.text.toString().trim()
                if (currentFolderTree == null) {
                    pendingVoiceAction = "OPEN_FOLDER_ROOT"
                    pendingOpenFolderName = requested
                    status.text = "पहले वह granted root folder चुनें जिसमें '$requested' मौजूद है।"
                    chooseDestination()
                } else {
                    openChildFolder(requested)
                    pendingOpenFolderName = ""
                }
            }
            "DELETE" -> deleteSelected()
            "RENAME" -> {
                val requested = pendingRenameName
                pendingRenameName = ""
                if (requested.isBlank()) renameSelected() else renameSelected(requested)
            }
            "SHARE" -> shareSelected()
            "COPY" -> {
                pendingVoiceAction = "COPY_DESTINATION"
                status.text = "अब Copy के लिए destination folder चुनें।"
                chooseDestination()
            }
            "MOVE" -> {
                pendingVoiceAction = "MOVE_DESTINATION"
                status.text = "अब Move के लिए destination folder चुनें।"
                chooseDestination()
            }
        }
    }

    private fun confirmMoveSelected() {
        android.app.AlertDialog.Builder(this).setTitle("फ़ाइल Move करें?")
            .setMessage("पहले destination में copy और size verification होगा। उसके बाद ही source delete करने की कोशिश होगी।")
            .setNegativeButton("रद्द", null)
            .setPositiveButton("Move") { _, _ -> copyOrMove(true) }.show()
    }

    private fun chooseSourceFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, 43)
    }

    private fun chooseDestination() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        ), 41)
    }

    private fun createFolder(requestedName: String? = null) {
        if (activeFileOperationThread?.isAlive == true) {
            status.text = "पहले चल रही file operation पूरी होने दें।"
            return
        }
        val tree = destinationTree ?: run { status.text = "पहले destination folder चुनें।"; return }
        val input = EditText(this).apply { hint = "नए folder का नाम"; setSingleLine(true); requestedName?.let { setText(it); setSelection(text.length) } }
        android.app.AlertDialog.Builder(this)
            .setTitle("नया Folder बनाएँ")
            .setMessage("चुने हुए destination के अंदर नया subfolder बनेगा।")
            .setView(input)
            .setNegativeButton("रद्द", null)
            .setPositiveButton("बनाएँ") { _, _ ->
                if (activeFileOperationThread?.isAlive == true) {
                    status.text = "File operation चल रही है; नया Folder अभी नहीं बनाया गया।"
                    return@setPositiveButton
                }
                val name = input.text.toString().trim()
                if (!SafFileNamePolicy.isValid(name)) {
                    status.text = "Folder का नाम मान्य नहीं है।"
                } else {
                    val result = runCatching {
                        val useCurrentFolder = currentFolderTree == tree && currentDocumentId.isNotBlank()
                        val parentUri = if (useCurrentFolder) {
                            DocumentsContract.buildDocumentUriUsingTree(tree, currentDocumentId)
                        } else tree
                        val duplicate = if (useCurrentFolder) {
                            folderContainsName(tree, currentDocumentId, name)
                        } else {
                            val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, tree)
                                ?: error("Destination folder उपलब्ध नहीं")
                            root.findFile(name) != null
                        }
                        require(!duplicate) { "इसी नाम का item पहले से मौजूद है" }
                        val created = DocumentsContract.createDocument(
                            contentResolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, name
                        ) ?: error("Folder create नहीं हो सका")
                        if (queryDisplayName(created) != name) {
                            runCatching { DocumentsContract.deleteDocument(contentResolver, created) }
                            error("Folder creation का परिणाम verify नहीं हुआ; partial folder हटाने की कोशिश की गई")
                        }
                    }
                    status.text = result.fold(
                        { "Folder बन गया: $name" },
                        { "Folder नहीं बना: ${it.message}" }
                    )
                }
            }.show()
    }

    private fun queryDisplayName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    private fun openSelected() {
        val uri = selectedUri ?: run { status.text = "पहले फ़ाइल चुनें।"; return }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, selectedMime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            status.text = "फ़ाइल को compatible app में खोलने का अनुरोध भेजा।"
        }.onFailure { status.text = "फ़ाइल नहीं खुली: ${it.message}" }
    }

    private fun copyOrMove(deleteSource: Boolean) {
        if (activeFileOperationThread?.isAlive == true) {
            status.text = "एक Copy / Move प्रक्रिया पहले से चल रही है।"
            return
        }
        val sources = selectedUris.ifEmpty { listOfNotNull(selectedUri) }.distinct()
        if (!FileSelectionPolicy.isAllowedCount(sources.size)) {
            status.text = "Copy/Move के लिए 1 से 10 फ़ाइलें चुनें।"
            return
        }
        val tree = destinationTree ?: run { status.text = "पहले destination folder चुनें।"; return }
        val targetTree = tree
        val useCurrentFolder = currentFolderTree == tree && currentDocumentId.isNotBlank()
        val targetDocumentId = if (useCurrentFolder) currentDocumentId
            else runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrDefault("")
        if (targetDocumentId.isBlank()) {
            status.text = "Destination document ID उपलब्ध नहीं; कोई file action नहीं किया गया।"
            return
        }
        sourceDeletionStarted = false
        status.text = if (deleteSource) "सभी फ़ाइलें पहले copy और verify होंगी; उसके बाद source हटेगा…" else "चुनी हुई फ़ाइलें copy और verify हो रही हैं…"
        val worker = Thread {
            val createdUris = mutableListOf<android.net.Uri>()
            val result = runCatching {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(targetTree, targetDocumentId)
                val entries = sources.map { uri ->
                    val name = queryDisplayName(uri)?.takeIf { it.isNotBlank() } ?: error("Source filename नहीं मिला")
                    require(name.none { it == '/' || it.code == 92 || it.isISOControl() }) { "Invalid source filename" }
                    Triple(uri, name, contentResolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "application/octet-stream")
                }
                require(FileSelectionPolicy.hasUniqueSafeNames(entries.map { it.second })) {
                    "फ़ाइल नाम असुरक्षित हैं या duplicate हैं; कोई overwrite नहीं किया गया"
                }
                entries.forEach { (source, name, mime) ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("File operation cancelled.")
                    runOnUiThread { if (!isFinishing && !isDestroyed) status.text = "फ़ाइल process हो रही है: " + name }
                    require(!folderContainsName(targetTree, targetDocumentId, name)) {
                        "Destination में " + name + " पहले से है; overwrite नहीं किया गया"
                    }
                    val target = DocumentsContract.createDocument(contentResolver, parentUri, mime, name)
                        ?: error("Destination file create नहीं हुई: " + name)
                    createdUris.add(target)
                    check(queryDisplayName(target) == name) { "Filename verification failed: " + name }
                    val sourceFingerprint = contentResolver.openInputStream(source).use { input ->
                        requireNotNull(input) { "Source read failed: " + name }
                        contentResolver.openOutputStream(target, "w").use { output ->
                            requireNotNull(output) { "Destination write failed: " + name }
                            SafFileCopyVerifier.copy(input, output)
                        }
                    }
                    val sourceLength = runCatching {
                        contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
                    }.getOrDefault(-1L)
                    val targetLength = runCatching {
                        contentResolver.openAssetFileDescriptor(target, "r")?.use { it.length } ?: -1L
                    }.getOrDefault(-1L)
                    if (sourceLength >= 0) check(sourceLength == sourceFingerprint.bytes) { "Source size changed: " + name }
                    if (targetLength >= 0) check(targetLength == sourceFingerprint.bytes) { "Destination size mismatch: " + name }
                    val targetFingerprint = contentResolver.openInputStream(target).use { input ->
                        requireNotNull(input) { "Destination reopen failed: " + name }
                        SafFileCopyVerifier.fingerprint(input)
                    }
                    check(SafFileCopyVerifier.matches(sourceFingerprint, targetFingerprint)) {
                        "SHA-256 verification failed: " + name
                    }
                }
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Copy operation cancelled before source deletion.")
                if (deleteSource) {
                    // This is the irreversible boundary: cancellation is honored before it,
                    // but not once source deletion begins, so a Move cannot be half-cancelled.
                    sourceDeletionStarted = true
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Move cancelled before source deletion.")
                    val deleted = mutableListOf<String>()
                    val retained = mutableListOf<String>()
                    entries.forEach { (uri, name, _) ->
                        val ok = runCatching {
                            androidx.documentfile.provider.DocumentFile.fromSingleUri(this, uri)?.delete() == true
                        }.getOrDefault(false)
                        if (ok) deleted.add(name) else retained.add(name)
                    }
                    if (retained.isEmpty()) "MOVE_OK:" + entries.size
                    else "MOVE_PARTIAL:" + deleted.joinToString(",") + "|" + retained.joinToString(",")
                } else "COPY_OK:" + entries.size
            }.onFailure {
                // Before source deletion starts, incomplete destination copies can be rolled back.
                // After that irreversible boundary, keep every verified destination copy: some
                // source files may already be gone, so cleanup could otherwise destroy the only copy.
                if (FileMoveRecoveryPolicy.shouldRollbackDestinationCopies(deleteSource, sourceDeletionStarted)) {
                    createdUris.asReversed().forEach { uri ->
                        runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
                    }
                }
            }
            sourceDeletionStarted = false
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status.text = result.fold({ message ->
                    when {
                        message.startsWith("MOVE_OK:") ->
                            "Move पूरा: " + message.substringAfter(":") + " फ़ाइलें verify हुईं और source हटाया गया।"
                        message.startsWith("MOVE_PARTIAL:") ->
                            "कुछ source हटे, कुछ नहीं। सभी verified copies destination में सुरक्षित हैं। विवरण: " + message.substringAfter(":")
                        message.startsWith("COPY_OK:") ->
                            "Copy पूरा: " + message.substringAfter(":") + " फ़ाइलें SHA-256 से verify हुईं।"
                        else -> "File operation पूरा।"
                    }
                }, { "File operation असफल; अधूरी destination copies हटाने की कोशिश की गई: " + (it.message ?: "unknown error") })
            }
            activeFileOperationThread = null
        }
        activeFileOperationThread = worker
        worker.start()
    }

    private fun cancelFileOperation() {
        val worker = activeFileOperationThread
        if (worker == null || !worker.isAlive) {
            status.text = "कोई file operation नहीं चल रहा।"
            return
        }
        if (sourceDeletionStarted) {
            status.text = "Move में source फ़ाइलें हटाना शुरू हो चुका है; अब बीच में रोकना सुरक्षित नहीं है। प्रक्रिया पूरी होने दें।"
            return
        }
        worker.interrupt()
        status.text = "रोकने का अनुरोध भेजा गया। Move में सभी destination copies verify होने के बाद ही source deletion शुरू होगा; उस सीमा से पहले cancellation लागू होगा।"
    }

    override fun onDestroy() {
        // Once Move starts deleting source files, interruption could leave an
        // ambiguous half-move. Let that irreversible phase finish; earlier copy
        // and verification phases remain cancellable and roll back partial targets.
        if (!sourceDeletionStarted) activeFileOperationThread?.interrupt()
        super.onDestroy()
    }

    private fun renameSelected(requestedName: String? = null) {
        if (activeFileOperationThread?.isAlive == true) {
            status.text = "पहले चल रही file operation पूरी होने दें।"
            return
        }
        val uri = selectedUri ?: run { status.text = "पहले फ़ाइल चुनें।"; return }
        val input = EditText(this).apply { setText(requestedName ?: selectedName); setSelection(text.length) }
        android.app.AlertDialog.Builder(this).setTitle("नया फ़ाइल नाम").setView(input)
            .setNegativeButton("रद्द", null)
            .setPositiveButton("नाम बदलें") { _, _ ->
                if (activeFileOperationThread?.isAlive == true) {
                    status.text = "File operation चल रही है; rename नहीं किया गया।"
                    return@setPositiveButton
                }
                val newName = input.text.toString().trim()
                if (!SafFileNamePolicy.isValid(newName)) {
                    status.text = "मान्य फ़ाइल नाम दें।"
                } else {
                    val renamed = runCatching { androidx.documentfile.provider.DocumentFile.fromSingleUri(this, uri)?.renameTo(newName) == true }.getOrDefault(false)
                    if (renamed) { selectedName = newName; filename.setText(newName); status.text = "फ़ाइल का नाम बदल गया: $newName" }
                    else status.text = "नाम नहीं बदला। इस provider में rename अनुमति उपलब्ध नहीं है।"
                }
            }.show()
    }

    private fun deleteSelected() {
        if (activeFileOperationThread?.isAlive == true) {
            status.text = "एक file operation पहले से चल रहा है।"
            return
        }
        val uris = selectedUris.ifEmpty { listOfNotNull(selectedUri) }.distinct()
        if (!FileSelectionPolicy.isAllowedCount(uris.size)) {
            status.text = "Delete के लिए 1 से 10 फ़ाइलें चुनें।"
            return
        }
        val names = uris.map { queryDisplayName(it) ?: "Unknown file" }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (uris.size == 1) "स्थायी रूप से Delete करें?" else uris.size.toString() + " फ़ाइलें स्थायी रूप से Delete करें?")
            .setMessage("यह कार्रवाई वापस नहीं हो सकती।\n\n" + names.joinToString("\n"))
            .setNegativeButton("रद्द", null)
            .setPositiveButton("Delete") { _, _ ->
                if (activeFileOperationThread?.isAlive == true) {
                    status.text = "File operation चल रही है; Delete नहीं किया गया।"
                    return@setPositiveButton
                }
                sourceDeletionStarted = false
                status.text = "चुनी हुई फ़ाइलें delete हो रही हैं…"
                val worker = Thread {
                    val deleted = mutableListOf<String>()
                    val failed = mutableListOf<String>()
                    val failedUris = mutableListOf<android.net.Uri>()
                    // Deletion is irreversible and cannot be rolled back. Once the
                    // confirmed batch begins, finish recording every per-file outcome
                    // rather than allowing Activity teardown/Stop to leave an unknown
                    // partially deleted selection.
                    sourceDeletionStarted = true
                    for (index in uris.indices) {
                        val uri = uris[index]
                        if (Thread.currentThread().isInterrupted) {
                            failed.addAll(names.drop(index))
                            failedUris.addAll(uris.drop(index))
                            break
                        }
                        val ok = runCatching {
                            androidx.documentfile.provider.DocumentFile.fromSingleUri(this, uri)?.delete() == true
                        }.getOrDefault(false)
                        if (ok) deleted.add(names[index]) else {
                            failed.add(names[index])
                            failedUris.add(uri)
                        }
                    }
                    sourceDeletionStarted = false
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        status.text = when {
                            failed.isEmpty() -> deleted.size.toString() + " फ़ाइलें delete हुईं।"
                            deleted.isEmpty() -> "कोई फ़ाइल delete नहीं हुई। प्रक्रिया रद्द हुई या provider ने अनुमति नहीं दी।"
                            else -> deleted.size.toString() + " फ़ाइलें delete हुईं; " + failed.size.toString() + " नहीं हुईं: " + failed.joinToString(", ")
                        }
                        selectedUris = failedUris.toList()
                        selectedUri = selectedUris.singleOrNull()
                        selectedName = when {
                            selectedUris.isEmpty() -> ""
                            selectedUris.size == 1 -> failed.first()
                            else -> selectedUris.size.toString() + " files selected"
                        }
                        filename.setText(selectedName)
                        activeFileOperationThread = null
                    }
                }
                activeFileOperationThread = worker
                worker.start()
            }.show()
    }

    private fun shareSelected() {
        val uris = selectedUris.ifEmpty { listOfNotNull(selectedUri) }
        if (uris.isEmpty()) { status.text = "पहले एक या कई फ़ाइलें चुनें।"; return }
        val shareAction = FileSelectionPolicy.shareAction(uris.size)
        if (shareAction == null) { status.text = "एक बार में 1 से 10 फ़ाइलें share की जा सकती हैं।"; return }
        runCatching {
            val multiple = shareAction == Intent.ACTION_SEND_MULTIPLE
            val send = Intent(shareAction).apply {
                type = if (multiple) "*/*" else selectedMime.ifBlank { "*/*" }
                if (multiple) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                else putExtra(Intent.EXTRA_STREAM, uris.single())
                val clip = android.content.ClipData.newUri(contentResolver, selectedName, uris.first())
                uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, if (multiple) "चुनी हुई फ़ाइलें किस ऐप में भेजें?" else "फ़ाइल किस ऐप में भेजें / Upload करें?"))
            status.text = if (multiple) "Android Sharesheet खुल गया। चुनी हुई " + uris.size + " फ़ाइलें destination app को दी जाएँगी; भेजना destination app में होगा।"
                else "Android Sharesheet खुल गया। भेजने के लिए destination app चुनें।"
        }.onFailure { status.text = "Share नहीं खुला: " + (it.message ?: "unknown error") }
    }

    private data class FolderEntry(
        val name: String,
        val mimeType: String,
        val uri: android.net.Uri,
        val documentId: String,
        val isDirectory: Boolean
    )

    private fun folderContainsName(tree: android.net.Uri, documentId: String, name: String): Boolean {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (cursor.getString(nameColumn).orEmpty().equals(name, true)) return true
            }
        }
        return false
    }

    private fun listCurrentEntries(): List<FolderEntry> {
        val tree = currentFolderTree ?: return emptyList()
        if (currentDocumentId.isBlank()) return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, currentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val entries = mutableListOf<FolderEntry>()
        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext() && entries.size < 500) {
                val documentId = cursor.getString(idColumn) ?: continue
                val name = cursor.getString(nameColumn).orEmpty()
                val mime = cursor.getString(mimeColumn).orEmpty()
                if (name.isBlank()) continue
                val childUri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                entries += FolderEntry(
                    name = name,
                    mimeType = mime,
                    uri = childUri,
                    documentId = documentId,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                )
            }
        }
        return entries.sortedWith(compareByDescending<FolderEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    private fun listCurrentFolder() {
        if (currentFolderTree == null || currentDocumentId.isBlank()) {
            status.text = "पहले SAF से अपना folder चुनें।"
            return
        }
        val children = runCatching { listCurrentEntries() }.getOrElse {
            status.text = "इस granted folder की सूची नहीं पढ़ी जा सकी: ${it.message.orEmpty().take(160)}"
            return
        }
        if (children.isEmpty()) {
            status.text = "इस granted folder में कोई दिखाई देने वाली file या subfolder नहीं है।"
            return
        }
        val labels = children.take(200).map { item ->
            (if (item.isDirectory) "📁 " else "📄 ") + item.name
        }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("इस Folder की सामग्री")
            .setItems(labels) { _, index ->
                val item = children[index]
                if (item.isDirectory) {
                    folderStack.add(currentDocumentId)
                    currentDocumentId = item.documentId
                    status.text = "Folder खोला गया: ${item.name}"
                    listCurrentFolder()
                } else {
                    selectedUri = item.uri
                    selectedUris = listOf(item.uri)
                    selectedName = item.name
                    selectedMime = item.mimeType.ifBlank { "*/*" }
                    filename.setText(selectedName)
                    status.text = "फ़ाइल चुनी गई: $selectedName"
                }
            }
            .setNegativeButton("बंद करें", null)
            .show()
        status.text = "Folder entries: ${children.size} • अधिकतम 200 दिखाई गईं"
    }

    private fun openChildFolder(requestedName: String) {
        val name = requestedName.trim()
        if (!SafFileNamePolicy.isValid(name)) {
            status.text = "Folder का सटीक नाम दें; path traversal स्वीकार नहीं है।"
            return
        }
        if (currentFolderTree == null || currentDocumentId.isBlank()) {
            status.text = "पहले SAF से अपना root folder चुनें।"
            return
        }
        val matches = runCatching {
            listCurrentEntries().filter { it.isDirectory && it.name.equals(name, true) }
        }.getOrElse {
            status.text = "Folder सूची नहीं पढ़ी जा सकी।"
            return
        }
        if (matches.size != 1) {
            status.text = if (matches.isEmpty()) "इस folder में '$name' नाम का subfolder नहीं मिला।"
                else "'$name' नाम के कई subfolder हैं; पहले सूची खोलकर सही चुनें।"
            if (matches.size > 1) listCurrentFolder()
            return
        }
        folderStack.add(currentDocumentId)
        currentDocumentId = matches.single().documentId
        status.text = "Folder खोला गया: $name"
        listCurrentFolder()
    }

    private fun goToParentFolder() {
        val parent = folderStack.removeLastOrNull()
        if (parent == null) {
            status.text = "यह SAF द्वारा चुना गया root folder है; इससे ऊपर जाने की अनुमति नहीं है।"
            return
        }
        currentDocumentId = parent
        listCurrentFolder()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        currentFolderTree?.let { outState.putString("current_folder_tree", it.toString()) }
        destinationTree?.let { outState.putString("destination_tree", it.toString()) }
        outState.putString("current_document_id", currentDocumentId)
        outState.putStringArrayList("selected_uris", ArrayList(selectedUris.map { it.toString() }))
        outState.putString("selected_name", selectedName)
        outState.putString("selected_mime", selectedMime)
        outState.putStringArrayList("folder_stack", ArrayList(folderStack))
        super.onSaveInstanceState(outState)
    }

    private fun requestMediaPermissions() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
            Build.VERSION.SDK_INT >= 33 -> arrayOf("android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO")
            Build.VERSION.SDK_INT >= 23 -> arrayOf("android.permission.READ_EXTERNAL_STORAGE")
            else -> emptyArray()
        }
        if (permissions.isNotEmpty()) requestPermissions(permissions, 42)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42) status.text = if (grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) "Media permission मिली। अब फ़ाइल खोजें या अधिक folders के लिए SAF अनुमति दें।" else "Media permission नहीं मिली; user-granted folder tree से फ़ाइल खोज सकते हैं।"
    }
    private fun search() {
        val result = locator.search(filename.text.toString(), folder.text.toString())
        latestMatches = result.matches
        status.text = result.message
        if (latestMatches.isNotEmpty()) {
            android.app.AlertDialog.Builder(this).setTitle("मिली हुई फ़ाइल चुनें")
                .setItems(latestMatches.map { "${it.displayName} • ${it.source} • ${it.relativePath}" }.toTypedArray()) { _, which ->
                    val item = latestMatches[which]
                    selectedUri = item.uri
                    selectedUris = listOf(item.uri)
                    selectedName = item.displayName
                    selectedMime = item.mimeType.ifBlank { "*/*" }
                    status.text = "फ़ाइल चुनी गई: ${item.displayName}"
                    val action = pendingVoiceAction
                    pendingVoiceAction = ""
                    if (action.isNotBlank()) runVoiceAction(action)
                }
                .setOnCancelListener {
                    pendingVoiceAction = ""
                    pendingRenameName = ""
                    status.text = "फ़ाइल चयन रद्द हुआ। कोई action नहीं किया गया।"
                }
                .show()
        } else {
            pendingVoiceAction = ""
            pendingRenameName = ""
        }
    }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText; setTextColor(Color.WHITE); setHintTextColor(0xFF8BAFB8.toInt())
        setPadding(dpUi(16), dpUi(12), dpUi(16), dpUi(12))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF102A36.toInt()); cornerRadius = 18f; setStroke(1, 0xFF2D8490.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(0xFF04161C.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF38C7D2.toInt()); cornerRadius = 18f; setStroke(1, 0xFF8AF1F1.toInt())
        }
        elevation = 7f; setPadding(dpUi(18), dpUi(12), dpUi(18), dpUi(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
        setOnClickListener { action() }
    }

    private fun dpUi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
