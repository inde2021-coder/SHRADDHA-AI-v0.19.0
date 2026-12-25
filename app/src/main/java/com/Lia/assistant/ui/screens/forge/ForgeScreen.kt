package com.Lia.assistant.ui.screens.forge

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.navigation.NavController
import com.Lia.assistant.forge.ForgeController
import com.Lia.assistant.forge.ForgePhase
import com.Lia.assistant.forge.WebsiteProjectArchive
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaEmptyState
import com.Lia.assistant.ui.components.NovaTextField
import com.Lia.assistant.ui.theme.LocalNovaColors

@Composable
fun ForgeScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val state by ForgeController.state.collectAsState()

    var showEditDialog by remember { mutableStateOf(false) }
    var editInput by remember { mutableStateOf("") }
    var useFallbackScene by remember { mutableStateOf(false) }
    var startMessage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val exportArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val htmlFile = ForgeController.state.value.file
        if (uri != null && htmlFile != null && htmlFile.exists()) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val html = htmlFile.readText()
                        val output = context.contentResolver.openOutputStream(uri) ?: error("Could not open selected ZIP destination.")
                        output.use { WebsiteProjectArchive.write(html, it, htmlFile.nameWithoutExtension).getOrThrow() }
                    }
                }
                result.onSuccess { Toast.makeText(context, "वेबसाइट प्रोजेक्ट ZIP एक्सपोर्ट हो गया।", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, it.localizedMessage ?: "ZIP एक्सपोर्ट विफल हुआ।", Toast.LENGTH_LONG).show() }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        when (state.phase) {
            ForgePhase.IDLE -> {
                var promptInput by remember { mutableStateOf("") }
                Column(
                    modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    NovaEmptyState(
                        title = "वेबसाइट फ़ोर्ज",
                        subtitle = "बताएँ कि श्रद्धा AI आपके लिए कैसी वेबसाइट या Android-अनुकूल वेब अनुभव बनाए।"
                    )
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it.take(6000) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("उदाहरण: प्रोडक्ट कैटलॉग, कार्ट और एडमिन डैशबोर्ड वाली responsive शॉप वेबसाइट बनाएँ…") },
                        minLines = 4
                    )
                    NovaButton(
                        text = "वेबसाइट बनाएँ",
                        onClick = {
                            val result = ForgeController.start(context, promptInput)
                            startMessage = result.message
                            if (result is com.Lia.assistant.forge.ForgeStartResult.MissingKey) {
                                navController.navigate("api_keys")
                            }
                        },
                        enabled = promptInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (startMessage.isNotBlank()) Text(startMessage, color = colors.textSecondary)
                }
            }

            ForgePhase.BUILDING -> {
                if (useFallbackScene) {
                    ForgeFallbackScene(state = state)
                } else {
                    ForgeWebGlScene(
                        state = state,
                        onReady = {},
                        onRevealFinished = {},
                        onFailed = { useFallbackScene = true }
                    )
                }

                ForgeHud(
                    state = state,
                    onCancel = { ForgeController.cancel() }
                )
            }

            ForgePhase.DONE -> {
                val file = state.file
                val html = file?.readText() ?: ForgeController.partialHtml()

                GeneratedSiteView(html = html)

                ResultToolbar(
                    file = file,
                    onBack = { navController.popBackStack() },
                    onEdit = {
                        editInput = ""
                        showEditDialog = true
                    },
                    onRebuild = { ForgeController.retry(context) },
                    onDelete = {
                        file?.delete()
                        ForgeController.reset()
                        navController.popBackStack()
                    },
                    onExport = { exportArchive.launch("shraddha-website.zip") }
                )
            }

            ForgePhase.FAILED -> {
                NovaEmptyState(
                    title = "फ़ोर्ज प्रक्रिया रुक गई",
                    subtitle = state.error ?: "वेबसाइट बनाते समय कुछ गड़बड़ हुई।",
                    actionText = "फिर प्रयास करें",
                    onActionClick = { ForgeController.retry(context) }
                )
            }

            ForgePhase.CANCELLED -> {
                NovaEmptyState(
                    title = "फ़ोर्ज रद्द किया गया",
                    subtitle = "आपने वेबसाइट निर्माण रद्द किया।",
                    actionText = "नया शुरू करें",
                    onActionClick = { ForgeController.reset() }
                )
            }
        }

        // Edit Dialog
        if (showEditDialog) {
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = { Text(text = "वेबसाइट में सुधार करें", color = colors.textPrimary) },
                text = {
                    OutlinedTextField(
                        value = editInput,
                        onValueChange = { editInput = it.take(6_000) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("उदाहरण: accent रंग emerald करें, कॉफ़ी की कीमतें जोड़ें...")
                        },
                        minLines = 3,
                        maxLines = 5
                    )
                },
                confirmButton = {
                    NovaButton(
                        text = "बदलाव लागू करें",
                        onClick = {
                            showEditDialog = false
                            if (editInput.isNotBlank()) {
                                ForgeController.edit(context, editInput)
                            }
                        }
                    )
                },
                dismissButton = {
                    NovaButton(
                        text = "रद्द करें",
                        onClick = { showEditDialog = false },
                        type = NovaButtonType.TEXT
                    )
                },
                containerColor = colors.surfaceRaised
            )
        }
    }
}
