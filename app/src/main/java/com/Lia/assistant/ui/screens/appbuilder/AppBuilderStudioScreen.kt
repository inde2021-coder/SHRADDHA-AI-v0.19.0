package com.Lia.assistant.ui.screens.appbuilder

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import `in`.shraddha.ai.appbuilder.AppBuilderProject
import `in`.shraddha.ai.appbuilder.AppBuilderProjectCodec
import `in`.shraddha.ai.appbuilder.AppComponent
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Visual screen composer. Parent navigation supplies the route and handles project persistence/export. */
@Composable
fun AppBuilderStudioScreen(onExport: (projectJson: String, composeSource: String) -> Unit = { _, _ -> }) {
    var projectName by remember { mutableStateOf("My Shraddha App") }
    var screenTitle by remember { mutableStateOf("Welcome") }
    var packageName by remember { mutableStateOf("in.shraddha.generated") }
    var selectedType by remember { mutableStateOf(AppComponent.Type.TEXT) }
    val components = remember { mutableStateListOf<AppComponent>() }
    var status by remember { mutableStateOf("Add components, preview your screen, then export the project and Compose source.") }
    var showCode by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val store = remember(context) { EncryptedFeatureStore(context.applicationContext) }


    fun addComponent() {
        var next = components.size + 1
        while (components.any { it.id == "component$next" }) next++
        val id = "component" + next
        components.add(AppComponent(
            id = id,
            type = selectedType,
            label = when (selectedType) {
                AppComponent.Type.TEXT -> "Text label"
                AppComponent.Type.BUTTON -> "Action button"
                AppComponent.Type.TEXT_FIELD -> "Enter value"
                AppComponent.Type.SPACER -> ""
                AppComponent.Type.DIVIDER -> ""
            },
            value = if (selectedType == AppComponent.Type.TEXT_FIELD) "" else "",
            action = if (selectedType == AppComponent.Type.BUTTON) "on" + id.replaceFirstChar { it.uppercase() } else ""
        ))
        status = "Added $selectedType. Tap an item to edit its text."
    }

    val project = AppBuilderProject(
        id = "ShraddhaGeneratedScreen",
        name = projectName,
        packageName = packageName,
        screenTitle = screenTitle,
        components = components.toList()
    )
    val encoded = if (components.isNotEmpty()) AppBuilderProjectCodec.encode(project) else Result.failure(IllegalStateException("Add at least one component."))
    val generated = if (components.isNotEmpty()) AppBuilderProjectCodec.generateCompose(project) else Result.failure(IllegalStateException("Add at least one component."))
    val jsonExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = encoded.getOrNull()
        if (uri != null && payload != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) } ?: error("Cannot write project file.") }
                .onSuccess { status = "Project JSON exported." }
                .onFailure { status = "Project export failed: ${it.message}" }
        }
    }
    val projectImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val output = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        require(output.length + count <= 256_000) { "Project file exceeds 256 KB." }
                        output.append(buffer, 0, count)
                    }
                    output.toString()
                } ?: error("Cannot open the selected project file.")
                AppBuilderProjectCodec.decode(raw).getOrThrow()
            }.onSuccess { saved ->
                projectName = saved.name
                screenTitle = saved.screenTitle
                packageName = saved.packageName
                components.clear()
                components.addAll(saved.components)
                status = "Project imported and validated. Save locally to keep an encrypted copy."
            }.onFailure { status = "Project import failed: ${it.localizedMessage ?: "invalid project file"}" }
        }
    }
    val androidProjectExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            runCatching {
                val files = AppBuilderProjectCodec.generateAndroidProjectFiles(project).getOrThrow()
                val output = context.contentResolver.openOutputStream(uri) ?: error("Cannot create Android project ZIP.")
                output.use { raw ->
                    ZipOutputStream(raw).use { zip ->
                        files.forEach { (name, content) ->
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(content.toByteArray(Charsets.UTF_8))
                            zip.closeEntry()
                        }
                    }
                }
            }.onSuccess { status = "Android Studio project ZIP exported. Extract it and open the folder in Android Studio." }
                .onFailure { status = "Android project export failed: ${it.localizedMessage ?: "unknown error"}" }
        }
    }
    val sourceExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-kotlin")) { uri ->
        val payload = generated.getOrNull()
        if (uri != null && payload != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) } ?: error("Cannot write Kotlin source.") }
                .onSuccess { status = "Compose Kotlin source exported. Button actions still require app-specific implementation." }
                .onFailure { status = "Source export failed: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Visual App Builder", style = MaterialTheme.typography.headlineSmall)
        Text("Compose a screen from reusable Android UI components.")
        OutlinedTextField(projectName, { projectName = it.take(80) }, label = { Text("App / project name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(screenTitle, { screenTitle = it.take(80) }, label = { Text("Screen title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(packageName, { packageName = it.take(100) }, label = { Text("Generated package") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(selectedType.name.replace("_", " ")) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AppComponent.Type.values().forEach { type ->
                        DropdownMenuItem(text = { Text(type.name.replace("_", " ")) }, onClick = { selectedType = type; menuOpen = false })
                    }
                }
            }
            Button(onClick = { addComponent() }, enabled = components.size < 100, modifier = Modifier.fillMaxWidth()) { Text("Add component") }
        }
        Text("Live screen preview • ${components.size}/100 components", style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(screenTitle, style = MaterialTheme.typography.titleLarge)
                components.forEachIndexed { index, item ->
                    when (item.type) {
                        AppComponent.Type.TEXT -> Text(item.label)
                        AppComponent.Type.BUTTON -> Button(onClick = { status = "Preview only: wire action ${item.action} in your app logic." }) { Text(item.label) }
                        AppComponent.Type.TEXT_FIELD -> OutlinedTextField(value = item.value, onValueChange = {}, label = { Text(item.label) }, enabled = false, modifier = Modifier.fillMaxWidth())
                        AppComponent.Type.SPACER -> Spacer(Modifier.height(12.dp))
                        AppComponent.Type.DIVIDER -> HorizontalDivider()
                    }
                    OutlinedTextField(
                        value = item.label,
                        onValueChange = { value -> components[index] = item.copy(label = value.take(120)) },
                        label = { Text("Component ${index + 1} label") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (item.type == AppComponent.Type.TEXT_FIELD) {
                        OutlinedTextField(
                            value = item.value,
                            onValueChange = { value -> components[index] = item.copy(value = value.take(500)) },
                            label = { Text("Initial field value") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    if (item.type == AppComponent.Type.BUTTON) {
                        OutlinedTextField(
                            value = item.action,
                            onValueChange = { value -> components[index] = item.copy(action = value.take(80)) },
                            label = { Text("Button action key") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("#${index + 1} ${item.type.name}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            if (index > 0) {
                                val current = components.removeAt(index)
                                components.add(index - 1, current)
                            }
                        }, enabled = index > 0, modifier = Modifier.fillMaxWidth()) { Text("Move up") }
                        TextButton(onClick = {
                            if (index < components.lastIndex) {
                                val current = components.removeAt(index)
                                components.add(index + 1, current)
                            }
                        }, enabled = index < components.lastIndex, modifier = Modifier.fillMaxWidth()) { Text("Move down") }
                        TextButton(onClick = { components.removeAt(index) }, modifier = Modifier.fillMaxWidth()) { Text("Remove component") }
                    }
                }
                if (components.isEmpty()) Text("Your app screen preview will appear here.")
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { projectImport.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = Modifier.fillMaxWidth()) { Text("Import JSON") }
            OutlinedButton(onClick = {
                val json = encoded.getOrElse { status = it.message ?: "Project validation failed."; return@OutlinedButton }
                store.put("app_builder_project_v1", json).onSuccess { status = "Project saved in encrypted device storage." }
                    .onFailure { status = "Project save failed: ${it.message}" }
            }, enabled = components.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Save locally") }
            OutlinedButton(onClick = {
                val raw = store.get("app_builder_project_v1").getOrElse { status = it.message ?: "Project load failed."; return@OutlinedButton }
                if (raw.isBlank()) status = "No saved App Builder project found."
                else AppBuilderProjectCodec.decode(raw).onSuccess { saved ->
                    projectName = saved.name
                    screenTitle = saved.screenTitle
                    packageName = saved.packageName
                    components.clear()
                    components.addAll(saved.components)
                    status = "Encrypted project loaded."
                }.onFailure { status = "Saved project is invalid: ${it.message}" }
            }, modifier = Modifier.fillMaxWidth()) { Text("Load saved") }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showCode = !showCode }, modifier = Modifier.fillMaxWidth()) { Text(if (showCode) "Hide code" else "View code") }
            Button(onClick = {
                val json = encoded.getOrElse { status = it.message ?: "Project validation failed."; return@Button }
                val source = generated.getOrElse { status = it.message ?: "Code generation failed."; return@Button }
                onExport(json, source)
                jsonExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}.shraddha.json")
            }, enabled = components.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Export JSON") }
            OutlinedButton(onClick = {
                generated.getOrElse { status = it.message ?: "Code generation failed."; return@OutlinedButton }
                sourceExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}Screen.kt")
            }, enabled = components.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Export Kotlin") }
            Button(onClick = {
                AppBuilderProjectCodec.generateAndroidProjectFiles(project)
                    .onSuccess { androidProjectExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}-AndroidStudio.zip") }
                    .onFailure { status = it.message ?: "Android project generation failed." }
            }, enabled = components.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Export Android ZIP") }
        }
        if (showCode) {
            Text("Generated Compose source", style = MaterialTheme.typography.titleMedium)
            Text(generated.getOrElse { it.message ?: "Invalid project" }, style = MaterialTheme.typography.bodySmall)
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
