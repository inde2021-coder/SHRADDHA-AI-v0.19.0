package com.Lia.assistant.ui.screens.forge

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
                result.onSuccess { Toast.makeText(context, "Website project ZIP exported.", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, it.localizedMessage ?: "ZIP export failed.", Toast.LENGTH_LONG).show() }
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
                    modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    NovaEmptyState(
                        title = "Website Forge",
                        subtitle = "Describe the website or Android-friendly web experience you want Shraddha AI to build."
                    )
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it.take(6000) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Describe your app or website") },
                        placeholder = { Text("Example: Build a responsive shop website with product catalog, cart and admin dashboard…") },
                        minLines = 4
                    )
                    NovaButton(
                        text = "Forge Website",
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
                    title = "Forge Interrupted",
                    subtitle = state.error ?: "Something went wrong while generating the website.",
                    actionText = "Try Again",
                    onActionClick = { ForgeController.retry(context) }
                )
            }

            ForgePhase.CANCELLED -> {
                NovaEmptyState(
                    title = "Forge Cancelled",
                    subtitle = "Website generation was cancelled by you.",
                    actionText = "Start New",
                    onActionClick = { ForgeController.reset() }
                )
            }
        }

        // Edit Dialog
        if (showEditDialog) {
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = { Text(text = "Refine Website", color = colors.textPrimary) },
                text = {
                    NovaTextField(
                        value = editInput,
                        onValueChange = { editInput = it },
                        placeholder = "e.g. Change accent to emerald, add coffee pricing..."
                    )
                },
                confirmButton = {
                    NovaButton(
                        text = "Apply Changes",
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
                        text = "Cancel",
                        onClick = { showEditDialog = false },
                        type = NovaButtonType.TEXT
                    )
                },
                containerColor = colors.surfaceRaised
            )
        }
    }
}
