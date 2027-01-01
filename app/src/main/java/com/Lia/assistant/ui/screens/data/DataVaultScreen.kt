package com.Lia.assistant.ui.screens.data

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.AssistantBrand
import com.Lia.assistant.data.NovaPreferences
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.cloud.FirebaseCloudVault
import `in`.shraddha.ai.cloud.CloudStorageBackupRevision
import `in`.shraddha.ai.future.SecureBackupCodec
import `in`.shraddha.ai.future.UserBackupManager
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.brain.UnifiedMemoryRepository
import `in`.shraddha.ai.brain.LocalKnowledgeDocumentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import androidx.compose.foundation.layout.navigationBarsPadding

private val BUILT_IN_CURRICULUM_FILES = listOf(
    "CORE-10-DOMAINS-PRACTICAL-LESSONS.md",
    "FIVE-LANGUAGE-CAPABILITY-AND-LESSON-SPEC.md",
    "BABY-CARE-0-2-LESSON-LIBRARY.md",
    "KIDS-FOUNDATION-3-10-LESSON-LIBRARY.md",
    "ABACUS-8-LEVEL-COURSE.md",
    "MIND-ACTIVITIES-18-PLAYBOOK.md",
    "SHLOKA-MANTRA-KATHA-GITA-LEARNING-LIBRARY.md"
)

@Composable
fun DataVaultScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    val assistantName = NovaPreferences.getString(context, NovaPreferences.Keys.ASSISTANT_NAME, AssistantBrand.FULL_NAME)
        .trim().ifBlank { AssistantBrand.FULL_NAME }
    val backupFileName = assistantName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        .ifBlank { "assistant" } + "-backup.sba"
    var passphrase by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var cloudBackupConsent by remember { mutableStateOf(false) }
    var cloudBackupEmail by remember { mutableStateOf("") }
    var cloudBackupPassword by remember { mutableStateOf("") }
    var cloudBackupRevisions by remember { mutableStateOf(emptyList<CloudStorageBackupRevision>()) }
    var selectedCloudBackupRevision by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        onDispose { cloudBackupPassword = "" }
    }
    var showRestoreConfirmation by remember { mutableStateOf(false) }
    var memoryRecords by remember { mutableStateOf(emptyList<String>()) }
    var selectedMemoryKey by remember { mutableStateOf("") }
    var cloudDeleteConsent by remember { mutableStateOf(false) }
    var cloudEmail by remember { mutableStateOf("") }
    var cloudPassword by remember { mutableStateOf("") }
    var showMemoryDeleteConfirmation by remember { mutableStateOf(false) }
    var showClearLocalMemoryConfirmation by remember { mutableStateOf(false) }
    var showClearAllMemoriesConfirmation by remember { mutableStateOf(false) }
    var memoryConflict by remember { mutableStateOf<UnifiedMemoryRepository.ConflictPreview?>(null) }
    var knowledgeDocuments by remember { mutableStateOf(emptyList<LocalKnowledgeDocumentStore.Document>()) }
    var knowledgeQuery by remember { mutableStateOf("") }
    var knowledgeResults by remember { mutableStateOf(emptyList<LocalKnowledgeDocumentStore.SearchHit>()) }
    var knowledgeCloudConsent by remember { mutableStateOf(false) }
    var knowledgeCloudEmail by remember { mutableStateOf("") }
    var knowledgeCloudPassword by remember { mutableStateOf("") }

    LaunchedEffect(context) {
        isBusy = true
        val loaded = withContext(Dispatchers.IO) {
            val memories = runCatching {
                EncryptedFeatureStore(context.applicationContext).getAllWithPrefixes(setOf("memory_")).getOrThrow()
            }
            val documents = runCatching {
                LocalKnowledgeDocumentStore(context.applicationContext).listDocuments().getOrThrow()
            }
            memories to documents
        }
        loaded.first.onSuccess { values ->
            memoryRecords = values.keys.map { it.removePrefix("memory_") }.sorted()
        }
        loaded.second.onSuccess { knowledgeDocuments = it }
        status = buildString {
            append(if (isEnglishUi) "Memory: " else "मेमोरी: ").append(memoryRecords.size).append(if (isEnglishUi) " records • Knowledge: " else " रिकॉर्ड • ज्ञान: ")
            append(knowledgeDocuments.size).append(" documents")
            loaded.first.exceptionOrNull()?.let { append(" • Memory load error: ").append(it.message) }
            loaded.second.exceptionOrNull()?.let { append(" • Knowledge load error: ").append(it.message) }
        }
        isBusy = false
    }


    val knowledgePdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            status = if (isEnglishUi) "Knowledge PDF import cancelled." else "ज्ञान PDF इम्पोर्ट रद्द हुआ।"
        } else {
            scope.launch {
                isBusy = true
                val result = withContext(Dispatchers.IO) {
                    val label = uri.lastPathSegment?.substringAfterLast('/')?.take(120)?.ifBlank { if (isEnglishUi) "Imported PDF" else "इम्पोर्ट की गई PDF" } ?: if (isEnglishUi) "Imported PDF" else "इम्पोर्ट की गई PDF"
                    LocalKnowledgeDocumentStore(context.applicationContext).importPdf(
                        context = context.applicationContext,
                        consent = true,
                        id = java.util.UUID.randomUUID().toString().replace("-", ""),
                        title = label.removeSuffix(".pdf").take(160).ifBlank { if (isEnglishUi) "Imported PDF" else "इम्पोर्ट की गई PDF" },
                        sourceLabel = label,
                        pdfUri = uri
                    )
                }
                status = result.fold({ if (isEnglishUi) "PDF OCR import complete. Text is stored in the encrypted local Knowledge Brain." else "PDF OCR इम्पोर्ट पूरा हुआ। टेक्स्ट एन्क्रिप्टेड लोकल Knowledge Brain में सेव है।" },
                    { (if (isEnglishUi) "PDF import failed: " else "PDF इम्पोर्ट विफल: ") + it.message })
                isBusy = false
                if (result.isSuccess) knowledgeDocuments =
                    LocalKnowledgeDocumentStore(context.applicationContext).listDocuments().getOrDefault(emptyList())
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val envelope = pendingExport
        pendingExport = null
        if (uri == null || envelope == null) {
            status = if (isEnglishUi) "Backup export cancelled. No file was written." else "बैकअप एक्सपोर्ट रद्द हुआ। कोई फ़ाइल नहीं लिखी गई।"
            isBusy = false
        } else {
            scope.launch {
                isBusy = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val output = context.contentResolver.openOutputStream(uri, "wt")
                            ?: error("Could not open the selected backup destination.")
                        val bytes = envelope.toByteArray(StandardCharsets.UTF_8)
                        try {
                            output.use { it.write(bytes) }
                        } finally {
                            bytes.fill(0)
                        }
                    }
                }
                status = result.fold(
                    onSuccess = { "Encrypted backup file saved. Keep the passphrase separately; it cannot be recovered." },
                    onFailure = { it.message ?: "Could not save the encrypted backup file." }
                )
                isBusy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) {
            status = if (isEnglishUi) "Backup import cancelled." else "बैकअप इम्पोर्ट रद्द हुआ।"
        } else {
            scope.launch {
                isBusy = true
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Could not open the selected backup file.")
                        val bytes = input.use { stream ->
                            val output = object : ByteArrayOutputStream() {
                                fun clearSensitiveBuffer() {
                                    buf.fill(0)
                                    reset()
                                }
                            }
                            val buffer = ByteArray(8_192)
                            try {
                                var total = 0
                                while (true) {
                                    val count = stream.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= 2_100_000) { "Encrypted backup exceeds the 2.1 MB import limit." }
                                    output.write(buffer, 0, count)
                                }
                                output.toByteArray()
                            } finally {
                                buffer.fill(0)
                                output.clearSensitiveBuffer()
                            }
                        }
                        try {
                            String(bytes, StandardCharsets.UTF_8).also {
                                require(it.length in 40..2_100_000) { "Selected file is not a supported encrypted backup." }
                            }
                        } finally {
                            bytes.fill(0)
                        }
                    }
                }
                result.onSuccess {
                    pendingImport = it
                    showRestoreConfirmation = true
                    status = if (isEnglishUi) "Encrypted file opened. Confirm restore only if this is a trusted backup and you have the correct passphrase." else "एन्क्रिप्टेड फ़ाइल खुल गई। केवल भरोसेमंद बैकअप और सही पासफ़्रेज़ होने पर ही रिस्टोर की पुष्टि करें।"
                }.onFailure {
                    status = it.message ?: "Could not read the encrypted backup."
                }
                isBusy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().nightSky().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(
            title = if (isEnglishUi) "Data vault" else "डेटा वॉल्ट",
            navigationIcon = {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
                }
            }
        )

        NovaGlassCard {
            Text(if (isEnglishUi) "People memory" else "लोगों की मेमोरी", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(if (isEnglishUi) "Saved Shraddha memories appear here. Select a memory from the list to remove it. Separate Firebase consent is required for a cloud copy." else "Shraddha की सेव की गई यादें यहाँ दिखती हैं। सूची से याद चुनें और उसे हटाएँ। Cloud copy के लिए Firebase अनुमति अलग से चाहिए।", color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = if (isBusy) { if (isEnglishUi) "Loading…" else "लोड हो रहा है…" } else { if (isEnglishUi) "Refresh memories" else "यादें रीफ़्रेश करें" },
                onClick = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            EncryptedFeatureStore(context.applicationContext).getAllWithPrefixes(setOf("memory_"))
                        }
                        result.onSuccess { values ->
                            memoryRecords = values.keys.map { it.removePrefix("memory_") }.sorted()
                            if (selectedMemoryKey !in memoryRecords) selectedMemoryKey = ""
                            status = "Loaded ${memoryRecords.size} local memory record(s)."
                        }.onFailure { status = "Could not read encrypted memory index: ${it.message}" }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY
            )
            if (memoryRecords.isEmpty()) {
                Text(if (isEnglishUi) "No local memories found. Refresh memories." else "अभी कोई स्थानीय याद नहीं मिली। यादें रीफ़्रेश करें।", color = colors.textTertiary, fontSize = 12.sp)
            } else {
                memoryRecords.take(50).forEach { key ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(key, color = colors.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        NovaButton(
                            text = if (selectedMemoryKey == key) { if (isEnglishUi) "Selected" else "चुना गया" } else { if (isEnglishUi) "Select" else "चुनें" },
                            onClick = { selectedMemoryKey = key },
                            type = NovaButtonType.TEXT
                        )
                    }
                }
            }
            NovaButton(
                text = if (isEnglishUi) "Compare local and cloud copies" else "लोकल और क्लाउड कॉपी की तुलना करें",
                onClick = {
                    if (!cloudDeleteConsent) status = "Enable explicit Firebase consent and enter credentials before comparing cloud copies."
                    else if (!selectedMemoryKey.matches(Regex("[A-Za-z0-9_-]{1,64}"))) status = "Select a valid memory record key first."
                    else scope.launch {
                        isBusy = true
                        val preview = withContext(Dispatchers.IO) {
                            UnifiedMemoryRepository(context.applicationContext).compareLocalAndCloud(
                                selectedMemoryKey, true, cloudEmail, cloudPassword
                            )
                        }
                        preview.onSuccess { memoryConflict = it; status = if (it.differs) "Conflict found. Choose which copy should win." else "No conflicting copies found, or only one copy exists." }
                            .onFailure { status = it.localizedMessage ?: "Could not compare memory copies." }
                        isBusy = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY,
                enabled = !isBusy && selectedMemoryKey.matches(Regex("[A-Za-z0-9_-]{1,64}"))
            )
            memoryConflict?.let { conflict ->
                Text((if (isEnglishUi) "On device: " else "डिवाइस पर: ") + (conflict.localValue?.take(180) ?: if (isEnglishUi) "Unavailable" else "अनुपलब्ध"), color = colors.textSecondary, fontSize = 12.sp)
                Text((if (isEnglishUi) "In cloud: " else "क्लाउड पर: ") + (conflict.cloudValue?.take(180) ?: if (isEnglishUi) "Unavailable" else "अनुपलब्ध"), color = colors.textSecondary, fontSize = 12.sp)
                if (conflict.differs) {
                    NovaButton(text = if (isEnglishUi) "Keep local • upload to cloud" else "लोकल रखें • क्लाउड पर अपलोड करें", onClick = {
                        scope.launch {
                            isBusy = true
                            val result = withContext(Dispatchers.IO) {
                                UnifiedMemoryRepository(context.applicationContext).resolveConflict(conflict.key, "local", true, cloudEmail, cloudPassword)
                            }
                            result.onSuccess { status = it.message; memoryConflict = null }
                                .onFailure { status = it.localizedMessage ?: "Could not resolve conflict." }
                            isBusy = false
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !isBusy)
                    NovaButton(text = if (isEnglishUi) "Keep cloud • restore to device" else "क्लाउड रखें • डिवाइस पर रीस्टोर करें", onClick = {
                        scope.launch {
                            isBusy = true
                            val result = withContext(Dispatchers.IO) {
                                UnifiedMemoryRepository(context.applicationContext).resolveConflict(conflict.key, "cloud", true, cloudEmail, cloudPassword)
                            }
                            result.onSuccess { status = it.message; memoryConflict = null }
                                .onFailure { status = it.localizedMessage ?: "Could not resolve conflict." }
                            isBusy = false
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !isBusy, type = NovaButtonType.SECONDARY)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = cloudDeleteConsent, onCheckedChange = { cloudDeleteConsent = it; if (!it) cloudPassword = "" })
                Text(if (isEnglishUi) "Allow authenticated Firebase actions (compare, resolve conflicts, or delete cloud copies)" else "प्रमाणित Firebase कार्रवाई की अनुमति दें (तुलना, टकराव समाधान या क्लाउड कॉपी हटाना)", color = colors.textSecondary, fontSize = 12.sp)
            }
            if (cloudDeleteConsent) {
                NovaTextField(value = cloudEmail, onValueChange = { cloudEmail = it.take(254) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Firebase account email" else "Firebase अकाउंट ईमेल")
                NovaTextField(value = cloudPassword, onValueChange = { cloudPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Firebase password" else "Firebase पासवर्ड", secret = true)
            }
            NovaButton(
                text = if (isEnglishUi) "Clear all memories on this phone" else "इस फोन की सभी यादें साफ़ करें",
                onClick = { showClearLocalMemoryConfirmation = true },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY,
                enabled = !isBusy && memoryRecords.isNotEmpty()
            )
            NovaButton(
                text = if (isEnglishUi) "Delete all local and Firebase memories" else "लोकल और Firebase की सभी यादें मिटाएँ",
                onClick = {
                    if (!cloudDeleteConsent || cloudEmail.isBlank() || cloudPassword.length < 8) {
                        status = "Enable Firebase operations and enter the account email/password before full cloud deletion."
                    } else showClearAllMemoriesConfirmation = true
                },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY,
                enabled = !isBusy && cloudDeleteConsent && cloudEmail.isNotBlank() && cloudPassword.length >= 8
            )
            NovaButton(
                text = if (isEnglishUi) "Delete selected memory" else "चुनी हुई याद हटाएँ",
                onClick = { if (selectedMemoryKey.matches(Regex("[A-Za-z0-9_-]{1,64}"))) showMemoryDeleteConfirmation = true else status = "Select a valid memory record key first." },
                modifier = Modifier.fillMaxWidth(),
                type = NovaButtonType.SECONDARY,
                enabled = !isBusy && selectedMemoryKey.matches(Regex("[A-Za-z0-9_-]{1,64}"))
            )
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Personal knowledge center" else "व्यक्तिगत ज्ञान केंद्र", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(if (isEnglishUi) "Import PDFs with Hindi/English OCR, search source-based encrypted notes, and optionally sync records across devices." else "Hindi/English OCR के साथ PDF इम्पोर्ट करें, स्रोत-आधारित एन्क्रिप्टेड नोट्स खोजें और चाहें तो रिकॉर्ड डिवाइसों के बीच सिंक करें।", color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = if (isBusy) "Installing curriculum…" else "INSTALL SHRADDHA TRAINING LIBRARY",
                onClick = {
                    scope.launch {
                        isBusy = true
                        val result = withContext(Dispatchers.IO) {
                            val store = LocalKnowledgeDocumentStore(context.applicationContext)
                            var installed = 0
                            val failures = mutableListOf<String>()
                            BUILT_IN_CURRICULUM_FILES.forEach { fileName ->
                                runCatching {
                                    val content = context.assets.open(fileName).bufferedReader(Charsets.UTF_8).use { it.readText() }
                                    val title = fileName.removeSuffix(".md").replace('-', ' ')
                                    val id = "curriculum-" + fileName.removeSuffix(".md")
                                        .lowercase().replace(Regex("[^a-z0-9_-]"), "-").take(48)
                                    store.importText(
                                        consent = true,
                                        id = id,
                                        title = title,
                                        sourceLabel = "Shraddha AI curated curriculum • v1.0",
                                        content = content
                                    ).getOrThrow()
                                }.onSuccess { installed++ }
                                    .onFailure { failures += "$fileName: ${it.message ?: "import failed"}" }
                            }
                            installed to failures
                        }
                        knowledgeDocuments = LocalKnowledgeDocumentStore(context.applicationContext)
                            .listDocuments().getOrDefault(emptyList())
                        status = buildString {
                            append("Installed/updated ${result.first} of ${BUILT_IN_CURRICULUM_FILES.size} built-in curriculum packs in encrypted local Knowledge Brain.")
                            if (result.second.isNotEmpty()) append(" Errors: ").append(result.second.joinToString(" • "))
                            append(" No Firebase upload or API call was made.")
                        }
                        isBusy = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy,
                type = NovaButtonType.SECONDARY
            )
            NovaButton(text = if (isEnglishUi) "Import PDF with OCR" else "OCR के साथ PDF इम्पोर्ट करें", onClick = { knowledgePdfLauncher.launch(arrayOf("application/pdf")) },
                modifier = Modifier.fillMaxWidth(), enabled = !isBusy)
            NovaButton(text = if (isEnglishUi) "Refresh knowledge documents" else "ज्ञान दस्तावेज़ रीफ़्रेश करें", onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { LocalKnowledgeDocumentStore(context.applicationContext).listDocuments() }
                    result.onSuccess { knowledgeDocuments = it; status = "Loaded ${it.size} knowledge document(s)." }
                        .onFailure { status = "Could not load documents: ${it.message}" }
                }
            }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.SECONDARY)
            NovaTextField(value = knowledgeQuery, onValueChange = { knowledgeQuery = it.take(300) },
                modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Search in Hindi or English" else "हिंदी या अंग्रेज़ी में खोजें")
            NovaButton(text = if (isEnglishUi) "Search knowledge" else "ज्ञान खोजें", onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { LocalKnowledgeDocumentStore(context.applicationContext).search(knowledgeQuery) }
                    result.onSuccess { knowledgeResults = it; status = "Found ${it.size} cited sections." }
                        .onFailure { status = "Search failed: ${it.message}" }
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = knowledgeQuery.isNotBlank() && !isBusy, type = NovaButtonType.SECONDARY)
            knowledgeResults.forEach { hit ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(hit.title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(hit.excerpt, color = colors.textSecondary, fontSize = 12.sp)
                    Text(hit.citation, color = colors.accent, fontSize = 12.sp)
                }
            }
            Text((if (isEnglishUi) "Documents: " else "दस्तावेज़: ") + knowledgeDocuments.size, color = colors.textSecondary, fontSize = 12.sp)
            knowledgeDocuments.forEach { document ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(document.title, color = colors.textPrimary, fontSize = 12.sp)
                    Text(document.sourceLabel, color = colors.textTertiary, fontSize = 12.sp)
                    NovaButton(text = if (isEnglishUi) "Delete" else "मिटाएँ", onClick = {
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                LocalKnowledgeDocumentStore(context.applicationContext).delete(document.id)
                            }
                            status = result.fold({ if (isEnglishUi) "Knowledge document deleted." else "ज्ञान दस्तावेज़ हटा दिया गया।" }, { (if (isEnglishUi) "Delete failed: " else "मिटाना विफल: ") + it.message })
                            knowledgeDocuments = LocalKnowledgeDocumentStore(context.applicationContext).listDocuments().getOrDefault(emptyList())
                            knowledgeResults = emptyList()
                        }
                    }, modifier = Modifier.fillMaxWidth(), type = NovaButtonType.TEXT)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = knowledgeCloudConsent, onCheckedChange = {
                    knowledgeCloudConsent = it
                    if (!it) knowledgeCloudPassword = ""
                })
                Text(if (isEnglishUi) "I explicitly consent to encrypted Firebase knowledge sync" else "मैं एन्क्रिप्टेड Firebase ज्ञान सिंक की स्पष्ट अनुमति देता/देती हूँ", color = colors.textSecondary, fontSize = 12.sp)
            }
            if (knowledgeCloudConsent) {
                NovaTextField(value = knowledgeCloudEmail, onValueChange = { knowledgeCloudEmail = it.take(254) },
                    modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Firebase account email" else "Firebase अकाउंट ईमेल")
                NovaTextField(value = knowledgeCloudPassword, onValueChange = { knowledgeCloudPassword = it.take(128) },
                    modifier = Modifier.fillMaxWidth(), placeholder = if (isEnglishUi) "Firebase password" else "Firebase पासवर्ड", secret = true)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaButton(text = "Sync", onClick = {
                        scope.launch {
                            isBusy = true
                            val result = withContext(Dispatchers.IO) {
                                LocalKnowledgeDocumentStore(context.applicationContext).syncToCloud(true, knowledgeCloudEmail, knowledgeCloudPassword)
                            }
                            knowledgeCloudPassword = ""
                            status = result.fold({ "Encrypted sync complete: $it document(s)." }, { "Cloud sync failed: ${it.message}" })
                            isBusy = false
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !isBusy && knowledgeCloudEmail.isNotBlank() && knowledgeCloudPassword.length >= 8)
                    NovaButton(text = "Restore", onClick = {
                        scope.launch {
                            isBusy = true
                            val result = withContext(Dispatchers.IO) {
                                LocalKnowledgeDocumentStore(context.applicationContext).restoreFromCloud(true, knowledgeCloudEmail, knowledgeCloudPassword)
                            }
                            knowledgeCloudPassword = ""
                            status = result.fold({ "Cloud restore complete: $it document(s)." }, { "Cloud restore failed: ${it.message}" })
                            if (result.isSuccess) knowledgeDocuments = LocalKnowledgeDocumentStore(context.applicationContext).listDocuments().getOrDefault(emptyList())
                            isBusy = false
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !isBusy && knowledgeCloudEmail.isNotBlank() && knowledgeCloudPassword.length >= 8,
                        type = NovaButtonType.SECONDARY)
                }
            }
        }

        NovaGlassCard(cornerRadius = 22.dp, elevation = 6.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, contentDescription = null, tint = colors.accent)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(if (isEnglishUi) "Encrypted backup and restore" else "एन्क्रिप्टेड बैकअप और रिस्टोर", color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(if (isEnglishUi) "Passphrase protected • you choose the file location" else "पासफ़्रेज़ से सुरक्षित • फ़ाइल स्थान आपके नियंत्रण में", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            Text(
                "This creates an encrypted backup file at a location you choose. An optional manual Firebase Storage backup is available separately after explicit consent; it never starts automatic cloud sync.",
                color = Color(0xFFFFC477), fontSize = 12.sp
            )
            Text(
                "Included: selected preferences, assistant name, tasks, knowledge graph, active project, digital-twin settings, conversation recap, audit trail, imported Personal Knowledge documents (content and source metadata), Expert Studio saved results, Project Lab milestone plans, Project Lab workflow checkpoints, multi-agent evidence, curriculum lesson completion, learned app profiles and encrypted app-workflow checkpoints (interrupted steps are restored non-resumable), local Personal Timeline/Skill/Routine memory records (up to 100 records / 250 KB), and opt-in daily research topics.",
                color = colors.textSecondary, fontSize = 12.sp
            )
            Text(
                "Excluded: API keys, gateway tokens, passwords, biometrics, guardian PINs, device-pairing secrets, Firebase cloud-vault records, local AI model/voice-pack files, and pending/in-flight device or network actions. Restoring a backup never replays queued actions.",
                color = colors.textSecondary, fontSize = 12.sp
            )
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Encrypted Firebase backup" else "एन्क्रिप्टेड Firebase बैकअप", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(
                "Optional off-device copy. The backup is first encrypted with your backup passphrase, then encrypted again before Firebase Storage upload. Firebase credentials and backup passphrase are never included in the backup.",
                color = colors.textSecondary, fontSize = 12.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = cloudBackupConsent,
                    onCheckedChange = {
                        cloudBackupConsent = it
                        if (!it) {
                            cloudBackupPassword = ""
                            cloudBackupRevisions = emptyList()
                            selectedCloudBackupRevision = ""
                        }
                    }
                )
                Text(if (isEnglishUi) "I explicitly consent to uploading/downloading encrypted backups with my Firebase account" else "मैं अपने Firebase खाते से एन्क्रिप्टेड बैकअप अपलोड/डाउनलोड की स्पष्ट अनुमति देता/देती हूँ", color = colors.textSecondary, fontSize = 12.sp)
            }
            if (cloudBackupConsent) {
                NovaTextField(
                    value = cloudBackupEmail,
                    onValueChange = { cloudBackupEmail = it.take(254) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = if (isEnglishUi) "Firebase account email" else "Firebase अकाउंट ईमेल"
                )
                NovaTextField(
                    value = cloudBackupPassword,
                    onValueChange = { cloudBackupPassword = it.take(128) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = if (isEnglishUi) "Firebase account password" else "Firebase खाते का पासवर्ड",
                    secret = true
                )
                NovaButton(
                    text = if (isBusy) "Uploading encrypted backup…" else "UPLOAD NEW CLOUD BACKUP",
                    onClick = {
                        if (cloudBackupEmail.isBlank() || cloudBackupPassword.length < 8) {
                            status = "Enter valid Firebase account credentials first."
                        } else if (passphrase.length < SecureBackupCodec.MIN_PASSPHRASE_LENGTH || passphrase != confirmation) {
                            status = "Enter and confirm the 12–128 character backup passphrase first."
                        } else {
                            val backupSecret = passphrase.toCharArray()
                            val account = cloudBackupEmail
                            val accountSecret = cloudBackupPassword
                            passphrase = ""
                            confirmation = ""
                            isBusy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    try {
                                        val encryptedEnvelope = UserBackupManager(context).export(backupSecret)
                                        FirebaseCloudVault(context.applicationContext)
                                            .signInAndUploadStorageBundle(account, accountSecret, encryptedEnvelope)
                                    } finally {
                                        backupSecret.fill('\u0000')
                                    }
                                }
                                status = result.fold(
                                    onSuccess = { "Encrypted cloud backup saved as revision $it." },
                                    onFailure = { "Cloud backup failed: ${it.localizedMessage ?: "unknown error"}" }
                                )
                                isBusy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy,
                    type = NovaButtonType.SECONDARY
                )
                NovaButton(
                    text = if (isBusy) "Loading cloud revisions…" else "REFRESH CLOUD BACKUP HISTORY",
                    onClick = {
                        if (cloudBackupEmail.isBlank() || cloudBackupPassword.length < 8) {
                            status = "Enter Firebase account credentials first."
                        } else {
                            isBusy = true
                            val account = cloudBackupEmail
                            val accountSecret = cloudBackupPassword
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    FirebaseCloudVault(context.applicationContext)
                                        .signInAndListStorageRevisions(account, accountSecret)
                                }
                                result.onSuccess {
                                    cloudBackupRevisions = it
                                    if (selectedCloudBackupRevision !in it.map { revision -> revision.id }) {
                                        selectedCloudBackupRevision = it.firstOrNull()?.id.orEmpty()
                                    }
                                    status = "Loaded ${it.size} encrypted cloud backup revision(s)."
                                }.onFailure {
                                    status = "Could not load cloud backup history: ${it.localizedMessage ?: "unknown error"}"
                                }
                                isBusy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy,
                    type = NovaButtonType.SECONDARY
                )
                cloudBackupRevisions.forEach { revision ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(
                            selected = selectedCloudBackupRevision == revision.id,
                            onClick = { selectedCloudBackupRevision = revision.id }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(revision.id, color = colors.textPrimary, fontSize = 12.sp)
                            Text("${revision.sizeBytes} bytes • ${revision.updatedAt}", color = colors.textTertiary, fontSize = 12.sp)
                        }
                    }
                }
                NovaButton(
                    text = if (isBusy) "Downloading encrypted backup…" else "RESTORE SELECTED CLOUD REVISION",
                    onClick = {
                        if (cloudBackupEmail.isBlank() || cloudBackupPassword.length < 8) {
                            status = "Enter Firebase account credentials first."
                        } else if (selectedCloudBackupRevision.isBlank()) {
                            status = "Select a cloud backup revision first."
                        } else if (passphrase.length < SecureBackupCodec.MIN_PASSPHRASE_LENGTH) {
                            status = "Enter the original backup passphrase before downloading a revision."
                        } else {
                            val account = cloudBackupEmail
                            val accountSecret = cloudBackupPassword
                            val revisionId = selectedCloudBackupRevision
                            isBusy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    FirebaseCloudVault(context.applicationContext)
                                        .signInAndLoadStorageRevision(account, accountSecret, revisionId)
                                }
                                result.onSuccess { envelope ->
                                    if (envelope.isNullOrBlank()) {
                                        status = "The selected cloud backup revision no longer exists."
                                    } else {
                                        pendingImport = envelope
                                        showRestoreConfirmation = true
                                        status = "Cloud backup downloaded and decrypted. Confirm only after checking the restore contents."
                                    }
                                }.onFailure {
                                    status = "Cloud backup download failed: ${it.localizedMessage ?: "unknown error"}"
                                }
                                isBusy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy && selectedCloudBackupRevision.isNotBlank(),
                    type = NovaButtonType.SECONDARY
                )
            }
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Backup passphrase" else "बैकअप पासफ़्रेज़", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            NovaTextField(
                value = passphrase,
                onValueChange = { passphrase = it.take(128) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = if (isEnglishUi) "${SecureBackupCodec.MIN_PASSPHRASE_LENGTH}-${SecureBackupCodec.MAX_PASSPHRASE_LENGTH} characters" else "${SecureBackupCodec.MIN_PASSPHRASE_LENGTH}-${SecureBackupCodec.MAX_PASSPHRASE_LENGTH} अक्षर",
                secret = true
            )
            NovaTextField(
                value = confirmation,
                onValueChange = { confirmation = it.take(128) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = if (isEnglishUi) "Confirm passphrase for export" else "एक्सपोर्ट के लिए पासफ़्रेज़ की पुष्टि करें",
                secret = true
            )
            Text(if (isEnglishUi) "The passphrase is never saved. SecureBackupCodec clears its CharArray after encryption/decryption." else "पासफ़्रेज़ कभी सेव नहीं होता। SecureBackupCodec एन्क्रिप्शन/डिक्रिप्शन के बाद अपना CharArray साफ़ कर देता है।", color = colors.textTertiary, fontSize = 12.sp)
            Text(if (isEnglishUi) "For safety, restore stops active microphone sessions and does not automatically restart the microphone or wake-word listener. Restart them yourself after checking permissions." else "सुरक्षा के लिए रिस्टोर सक्रिय माइक्रोफ़ोन सत्र रोकता है और माइक्रोफ़ोन या wake-word listener को अपने-आप शुरू नहीं करता। अनुमति जाँचने के बाद उन्हें स्वयं चालू करें।", color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = if (isBusy) "Preparing…" else if (isEnglishUi) "Create encrypted backup" else "एन्क्रिप्टेड बैकअप बनाएँ",
                onClick = {
                    if (passphrase.length < SecureBackupCodec.MIN_PASSPHRASE_LENGTH) {
                        status = "Passphrase must contain 12–128 characters."
                    } else if (passphrase != confirmation) {
                        status = "Passphrase confirmation does not match."
                    } else {
                        isBusy = true
                        val secret = passphrase.toCharArray()
                        passphrase = ""
                        confirmation = ""
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    try { UserBackupManager(context).export(secret) }
                                    finally { secret.fill('\u0000') }
                                }
                            }
                            result.onSuccess {
                                pendingExport = it
                                status = "Choose where to save the encrypted backup file."
                                exportLauncher.launch(backupFileName)
                            }.onFailure {
                                status = it.message ?: if (isEnglishUi) "Backup creation failed." else "बैकअप बनाना विफल हुआ।"
                                isBusy = false
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy
            )
        }

        NovaGlassCard {
            Text(if (isEnglishUi) "Restore encrypted backup" else "एन्क्रिप्टेड बैकअप रिस्टोर करें", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(if (isEnglishUi) "Select a previously exported .sba file. The file will be decrypted and verified before app data is changed." else "पहले एक्सपोर्ट की गई .sba फ़ाइल चुनें। ऐप डेटा बदलने से पहले फ़ाइल डिक्रिप्ट और सत्यापित होगी।", color = colors.textSecondary, fontSize = 12.sp)
            NovaButton(
                text = if (isEnglishUi) "Choose backup file" else "बैकअप फ़ाइल चुनें",
                onClick = {
                    if (passphrase.length < SecureBackupCodec.MIN_PASSPHRASE_LENGTH) {
                        status = "Enter the backup passphrase first (12–128 characters)."
                    } else {
                        importLauncher.launch(arrayOf("application/octet-stream", "application/*", "text/plain", "*/*"))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isBusy,
                type = NovaButtonType.SECONDARY
            )
        }

        if (status.isNotBlank()) {
            NovaGlassCard {
                Text(status, color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    if (showMemoryDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showMemoryDeleteConfirmation = false },
            title = { Text(if (isEnglishUi) "Delete memory record?" else "मेमोरी रिकॉर्ड मिटाएँ?") },
            text = {
                Text(
                    if (cloudDeleteConsent) "This deletes the selected encrypted record from Firebase mirrors and this device. The remote account will be authenticated first."
                    else "This deletes only the selected local encrypted record. Any cloud copy remains untouched."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showMemoryDeleteConfirmation = false
                    val key = selectedMemoryKey
                    scope.launch {
                        isBusy = true
                        val result = withContext(Dispatchers.IO) {
                            UnifiedMemoryRepository(context.applicationContext).delete(
                                key, cloudDeleteConsent, cloudEmail.takeIf { cloudDeleteConsent },
                                cloudPassword.takeIf { cloudDeleteConsent }
                            )
                        }
                        if (cloudDeleteConsent) cloudPassword = ""
                        status = result.fold(
                            onSuccess = { if (it) "Memory record deleted." else "Memory record was not found." },
                            onFailure = { "Memory deletion failed: ${it.message}" }
                        )
                        if (result.isSuccess) {
                            val refreshed = withContext(Dispatchers.IO) {
                                EncryptedFeatureStore(context.applicationContext).getAllWithPrefixes(setOf("memory_"))
                            }
                            memoryRecords = refreshed.getOrDefault(emptyMap()).keys.map { it.removePrefix("memory_") }.sorted()
                            selectedMemoryKey = ""
                            cloudPassword = ""
                        }
                        isBusy = false
                    }
                }) { Text(if (isEnglishUi) "Delete" else "मिटाएँ") }
            },
            dismissButton = { TextButton(onClick = { showMemoryDeleteConfirmation = false }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") } }
        )
    }

    if (showClearAllMemoriesConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearAllMemoriesConfirmation = false },
            title = { Text(if (isEnglishUi) "Delete all copies of memories?" else "मेमोरी की सभी कॉपियाँ मिटाएँ?") },
            text = { Text(if (isEnglishUi) "This permanently deletes every record in this account’s Firebase vault (Firestore and any configured Realtime Database mirror) and every local memory_ record on this device. Export an encrypted backup first. This cannot be undone." else "इससे इस खाते के Firebase vault (Firestore और कॉन्फ़िगर किए गए Realtime Database mirror) के सभी रिकॉर्ड और इस डिवाइस के सभी लोकल memory_ रिकॉर्ड स्थायी रूप से मिट जाएँगे। पहले एन्क्रिप्टेड बैकअप एक्सपोर्ट करें। इसे वापस नहीं किया जा सकता।") },
            confirmButton = {
                TextButton(onClick = {
                    showClearAllMemoriesConfirmation = false
                    scope.launch {
                        isBusy = true
                        val result = withContext(Dispatchers.IO) {
                            UnifiedMemoryRepository(context.applicationContext).clearAll(true, cloudEmail, cloudPassword)
                        }
                        status = result.fold(
                            onSuccess = { memoryRecords = emptyList(); selectedMemoryKey = ""; memoryConflict = null; cloudPassword = ""; it.message },
                            onFailure = { "Full memory deletion did not complete: ${it.message}" }
                        )
                        isBusy = false
                    }
                }) { Text(if (isEnglishUi) "Delete everywhere" else "हर जगह से मिटाएँ") }
            },
            dismissButton = { TextButton(onClick = { showClearAllMemoriesConfirmation = false }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") } }
        )
    }

    if (showClearLocalMemoryConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearLocalMemoryConfirmation = false },
            title = { Text(if (isEnglishUi) "Permanently delete all local memories?" else "सभी लोकल मेमोरी स्थायी रूप से मिटाएँ?") },
            text = {
                Text(if (isEnglishUi) "This permanently deletes every encrypted memory_ record saved on this device. Firebase cloud copies will not change. Export a backup first if you may need these records later." else "इससे इस डिवाइस पर सेव हर एन्क्रिप्टेड memory_ रिकॉर्ड स्थायी रूप से मिटेगा। Firebase क्लाउड कॉपियाँ नहीं बदलेंगी। भविष्य में ज़रूरत हो सकती है तो पहले बैकअप एक्सपोर्ट करें।")
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearLocalMemoryConfirmation = false
                    scope.launch {
                        isBusy = true
                        val result = withContext(Dispatchers.IO) {
                            UnifiedMemoryRepository(context.applicationContext).clearLocal()
                        }
                        status = result.fold(
                            onSuccess = {
                                memoryRecords = emptyList()
                                selectedMemoryKey = ""
                                "All local encrypted memory records were deleted. Firebase cloud copies were not changed."
                            },
                            onFailure = { "Could not clear local memories: ${it.message}" }
                        )
                        isBusy = false
                    }
                }) { Text(if (isEnglishUi) "Delete all local memories" else "सभी लोकल मेमोरी मिटाएँ") }
            },
            dismissButton = {
                TextButton(onClick = { showClearLocalMemoryConfirmation = false }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") }
            }
        )
    }

    if (showRestoreConfirmation && pendingImport != null) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirmation = false; pendingImport = null; passphrase = ""; confirmation = "" },
            title = { Text(if (isEnglishUi) "Restore this backup?" else "यह बैकअप रिस्टोर करें?") },
            text = {
                Text(
                    if (isEnglishUi) "This may replace assistant preferences, tasks, the knowledge graph, active projects, digital-twin settings, conversation memory, imported personal knowledge documents, Expert Studio results, Project Lab plans and workflow checkpoints, multi-agent evidence, course completion, and learned app profiles. Saved app workflows are restored as data only; they will not run automatically. Your consented daily research topics will be restored and scheduled again for 08:00; provider credentials remain on this device. Workflows that were in progress will be restored as paused/failed and will not be rerun; pending device/network actions are not included. API keys, gateway tokens, guardian PIN, biometrics, device-pairing secrets, Skill Factory packs, offline voice model files, Firebase cloud-vault records, contacts, messages, and private media are not restored. Continue only if you trust this file. If storage writing fails, the app will attempt to restore the previous data and reminders." else "इससे सहायक की प्राथमिकताएँ, कार्य, नॉलेज ग्राफ़, सक्रिय प्रोजेक्ट, डिजिटल-ट्विन सेटिंग्स, बातचीत की मेमोरी, आयात किए गए व्यक्तिगत ज्ञान दस्तावेज़, Expert Studio के परिणाम, Project Lab की योजनाएँ और वर्कफ़्लो चेकपॉइंट, मल्टी-एजेंट प्रमाण, पाठ्यक्रम की पूर्णता और सीखे गए ऐप प्रोफ़ाइल बदल सकते हैं। सेव किए गए ऐप वर्कफ़्लो केवल डेटा के रूप में रिस्टोर होंगे; वे अपने-आप नहीं चलेंगे। आपकी सहमति वाले दैनिक शोध विषय रिस्टोर होकर सुबह 08:00 बजे के लिए फिर शेड्यूल होंगे; प्रदाता क्रेडेंशियल इसी डिवाइस पर रहेंगे। बीच में चल रहे वर्कफ़्लो रुकी/विफल स्थिति में रिस्टोर होंगे और दोबारा नहीं चलेंगे; लंबित डिवाइस/नेटवर्क कार्रवाइयाँ शामिल नहीं होंगी। API keys, gateway tokens, guardian PIN, बायोमेट्रिक्स, डिवाइस-पेयरिंग सीक्रेट, Skill Factory पैक, ऑफ़लाइन वॉइस मॉडल फ़ाइलें, Firebase cloud-vault रिकॉर्ड, संपर्क, संदेश और निजी मीडिया रिस्टोर नहीं होंगे। केवल भरोसेमंद फ़ाइल होने पर आगे बढ़ें। स्टोरेज लिखने में विफलता होने पर ऐप पिछला डेटा और रिमाइंडर वापस रखने का प्रयास करेगा।",
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val envelope = pendingImport ?: return@TextButton
                    val secret = passphrase.toCharArray()
                    passphrase = ""
                    confirmation = ""
                    showRestoreConfirmation = false
                    pendingImport = null
                    isBusy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            try { UserBackupManager(context).restore(envelope, secret) } finally { secret.fill('\u0000') }
                        }
                        status = result.fold(
                            onSuccess = { if (isEnglishUi) "Backup restored. Reopen affected screens to refresh their status." else "बैकअप रिस्टोर हो गया। स्थिति रीफ़्रेश करने के लिए प्रभावित स्क्रीन दोबारा खोलें।" },
                            onFailure = { it.message ?: if (isEnglishUi) "Backup restore failed. The app attempted to preserve the previous data; check local data and reminders before continuing." else "बैकअप रिस्टोर विफल हुआ। ऐप ने पिछला डेटा वापस रखने का प्रयास किया है; आगे बढ़ने से पहले लोकल डेटा और रिमाइंडर जाँचें।" }
                        )
                        isBusy = false
                    }
                }) { Text(if (isEnglishUi) "Restore and replace" else "रिस्टोर करके बदलें") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirmation = false; pendingImport = null; passphrase = ""; confirmation = "" }) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") }
            }
        )
    }
}
