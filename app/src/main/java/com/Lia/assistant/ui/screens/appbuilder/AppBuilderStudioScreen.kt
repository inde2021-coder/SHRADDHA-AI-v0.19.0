package com.Lia.assistant.ui.screens.appbuilder

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.shraddha.ai.appbuilder.AppBuilderProject
import `in`.shraddha.ai.appbuilder.AppBuilderProjectCodec
import `in`.shraddha.ai.appbuilder.AppComponent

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

    fun addComponent() {
        val id = "component" + (components.size + 1)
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

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Visual App Builder", style = MaterialTheme.typography.headlineSmall)
        Text("Compose a screen from reusable Android UI components.")
        OutlinedTextField(projectName, { projectName = it.take(80) }, label = { Text("App / project name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(screenTitle, { screenTitle = it.take(80) }, label = { Text("Screen title") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(packageName, { packageName = it.take(100) }, label = { Text("Generated package") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menuOpen = true }) { Text(selectedType.name.replace("_", " ")) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AppComponent.Type.values().forEach { type ->
                        DropdownMenuItem(text = { Text(type.name.replace("_", " ")) }, onClick = { selectedType = type; menuOpen = false })
                    }
                }
            }
            Button(onClick = { addComponent() }, enabled = components.size < 100) { Text("Add component") }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("#${index + 1} ${item.type.name}: ${item.label.ifBlank { "(no label)" }}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { components.removeAt(index) }) { Text("Remove") }
                    }
                }
                if (components.isEmpty()) Text("Your app screen preview will appear here.")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showCode = !showCode }) { Text(if (showCode) "Hide generated code" else "View generated code") }
            Button(onClick = {
                val json = encoded.getOrElse { status = it.message ?: "Project validation failed."; return@Button }
                val source = generated.getOrElse { status = it.message ?: "Code generation failed."; return@Button }
                onExport(json, source)
                status = "Project JSON and Compose source passed validation and were handed to the export handler."
            }, enabled = components.isNotEmpty()) { Text("Export project") }
        }
        if (showCode) {
            Text("Generated Compose source", style = MaterialTheme.typography.titleMedium)
            Text(generated.getOrElse { it.message ?: "Invalid project" }, style = MaterialTheme.typography.bodySmall)
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
