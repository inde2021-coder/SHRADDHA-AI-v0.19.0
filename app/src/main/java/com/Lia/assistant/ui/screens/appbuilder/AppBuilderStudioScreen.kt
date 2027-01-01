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
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    var projectName by remember { mutableStateOf("") }
    var screenTitle by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(AppComponent.Type.TEXT) }
    val components = remember { mutableStateListOf<AppComponent>() }
    var status by remember { mutableStateOf(if (isEnglishUi) "Add components, preview the screen, then export the project and Compose source." else "कंपोनेंट जोड़ें, स्क्रीन का प्रीव्यू देखें और फिर प्रोजेक्ट व Compose सोर्स एक्सपोर्ट करें।") }
    var showCode by remember { mutableStateOf(false) }
    val store = remember(context) { EncryptedFeatureStore(context.applicationContext) }


    fun addComponent() {
        var next = components.size + 1
        while (components.any { it.id == "component$next" }) next++
        val id = "component" + next
        components.add(AppComponent(
            id = id,
            type = selectedType,
            label = when (selectedType) {
                AppComponent.Type.TEXT -> if (isEnglishUi) "Text label" else "टेक्स्ट लेबल"
                AppComponent.Type.BUTTON -> if (isEnglishUi) "Action button" else "एक्शन बटन"
                AppComponent.Type.TEXT_FIELD -> if (isEnglishUi) "Enter a value" else "वैल्यू दर्ज करें"
                AppComponent.Type.SPACER -> ""
                AppComponent.Type.DIVIDER -> ""
            },
            value = if (selectedType == AppComponent.Type.TEXT_FIELD) "" else "",
            action = if (selectedType == AppComponent.Type.BUTTON) "on" + id.replaceFirstChar { it.uppercase() } else ""
        ))
        status = if (isEnglishUi) "$selectedType added. Select an item to edit its text." else "$selectedType जोड़ा गया। टेक्स्ट बदलने के लिए आइटम चुनें।"
    }

    val project = AppBuilderProject(
        id = "ShraddhaGeneratedScreen",
        name = projectName,
        packageName = packageName,
        screenTitle = screenTitle,
        components = components.toList()
    )
    val encoded = if (components.isNotEmpty()) AppBuilderProjectCodec.encode(project) else Result.failure(IllegalStateException(if (isEnglishUi) "Add at least one component." else "कम से कम एक कंपोनेंट जोड़ें।"))
    val generated = if (components.isNotEmpty()) AppBuilderProjectCodec.generateCompose(project) else Result.failure(IllegalStateException(if (isEnglishUi) "Add at least one component." else "कम से कम एक कंपोनेंट जोड़ें।"))
    val jsonExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = encoded.getOrNull()
        if (uri != null && payload != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) } ?: error("Cannot write project file.") }
                .onSuccess { status = if (isEnglishUi) "Project JSON exported." else "प्रोजेक्ट JSON एक्सपोर्ट हो गया।" }
                .onFailure { status = (if (isEnglishUi) "Project export failed: " else "प्रोजेक्ट एक्सपोर्ट विफल: ") + it.message }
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
                        require(output.length + count <= 256_000) { if (isEnglishUi) "Project file exceeds 256 KB." else "प्रोजेक्ट फ़ाइल 256 KB से बड़ी है।" }
                        output.append(buffer, 0, count)
                    }
                    output.toString()
                } ?: error(if (isEnglishUi) "The selected project file could not be opened." else "चुनी गई प्रोजेक्ट फ़ाइल नहीं खुल सकी।")
                AppBuilderProjectCodec.decode(raw).getOrThrow()
            }.onSuccess { saved ->
                projectName = saved.name
                screenTitle = saved.screenTitle
                packageName = saved.packageName
                components.clear()
                components.addAll(saved.components)
                status = if (isEnglishUi) "Project imported and validated. Save it locally for an encrypted copy." else "प्रोजेक्ट इम्पोर्ट और सत्यापित हो गया। एन्क्रिप्टेड कॉपी के लिए इसे लोकल सेव करें।"
            }.onFailure { status = (if (isEnglishUi) "Project import failed: " else "प्रोजेक्ट इम्पोर्ट विफल: ") + (it.localizedMessage ?: if (isEnglishUi) "Invalid project file" else "अमान्य प्रोजेक्ट फ़ाइल") }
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
            }.onSuccess { status = if (isEnglishUi) "Android Studio project ZIP exported. Extract it and import the folder into Android Studio." else "Android Studio प्रोजेक्ट ZIP एक्सपोर्ट हो गया। ZIP खोलकर फ़ोल्डर Android Studio में इम्पोर्ट करें।" }
                .onFailure { status = (if (isEnglishUi) "Android project export failed: " else "Android प्रोजेक्ट एक्सपोर्ट विफल: ") + (it.localizedMessage ?: if (isEnglishUi) "Unknown error" else "अज्ञात त्रुटि") }
        }
    }
    val sourceExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-kotlin")) { uri ->
        val payload = generated.getOrNull()
        if (uri != null && payload != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) } ?: error(if (isEnglishUi) "Could not write Kotlin source file." else "Kotlin सोर्स फ़ाइल नहीं लिखी जा सकी।") }
                .onSuccess { status = if (isEnglishUi) "Compose Kotlin source exported. App-specific code still needs to be added for button actions." else "Compose Kotlin सोर्स एक्सपोर्ट हो गया। बटन एक्शन के लिए ऐप-विशिष्ट कोड अभी जोड़ना होगा।" }
                .onFailure { status = (if (isEnglishUi) "Source export failed: " else "सोर्स एक्सपोर्ट विफल: ") + it.message }
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (isEnglishUi) "Visual app builder" else "विज़ुअल ऐप बिल्डर", style = MaterialTheme.typography.headlineSmall)
        Text(if (isEnglishUi) "Build your screen with reusable Android UI components." else "दोबारा उपयोग होने वाले Android UI कंपोनेंट से अपनी स्क्रीन बनाएँ।")
        OutlinedTextField(projectName, { projectName = it.take(80) }, placeholder = { Text(if (isEnglishUi) "App / project name" else "ऐप / प्रोजेक्ट का नाम") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(screenTitle, { screenTitle = it.take(80) }, placeholder = { Text(if (isEnglishUi) "Screen title" else "स्क्रीन शीर्षक") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(packageName, { packageName = it.take(100) }, placeholder = { Text(if (isEnglishUi) "Example: in.example.generated" else "उदाहरण: in.example.generated") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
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
            Button(onClick = { addComponent() }, enabled = components.size < 100, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Add component" else "कंपोनेंट जोड़ें") }
        }
        Text((if (isEnglishUi) "Live screen preview • " else "लाइव स्क्रीन प्रीव्यू • ") + "${components.size}/100 " + (if (isEnglishUi) "components" else "कंपोनेंट"), style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(screenTitle, style = MaterialTheme.typography.titleLarge)
                components.forEachIndexed { index, item ->
                    when (item.type) {
                        AppComponent.Type.TEXT -> Text(item.label)
                        AppComponent.Type.BUTTON -> Button(onClick = { status = if (isEnglishUi) "Preview only: connect the ${item.action} action to your app logic." else "यह केवल प्रीव्यू है: ${item.action} एक्शन को अपने ऐप की लॉजिक से जोड़ें।" }) { Text(item.label) }
                        AppComponent.Type.TEXT_FIELD -> OutlinedTextField(value = item.value, onValueChange = {}, label = { Text(item.label) }, enabled = false, modifier = Modifier.fillMaxWidth())
                        AppComponent.Type.SPACER -> Spacer(Modifier.height(12.dp))
                        AppComponent.Type.DIVIDER -> HorizontalDivider()
                    }
                    OutlinedTextField(
                        value = item.label,
                        onValueChange = { value -> components[index] = item.copy(label = value.take(120)) },
                        placeholder = { Text((if (isEnglishUi) "Component " else "कंपोनेंट ") + "${index + 1} " + (if (isEnglishUi) "label" else "का लेबल")) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (item.type == AppComponent.Type.TEXT_FIELD) {
                        OutlinedTextField(
                            value = item.value,
                            onValueChange = { value -> components[index] = item.copy(value = value.take(500)) },
                            placeholder = { Text(if (isEnglishUi) "Initial field value" else "फ़ील्ड की शुरुआती वैल्यू") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                    if (item.type == AppComponent.Type.BUTTON) {
                        OutlinedTextField(
                            value = item.action,
                            onValueChange = { value -> components[index] = item.copy(action = value.take(80)) },
                            placeholder = { Text(if (isEnglishUi) "Button action key" else "बटन एक्शन की") },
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
                        }, enabled = index > 0, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Move up" else "ऊपर करें") }
                        TextButton(onClick = {
                            if (index < components.lastIndex) {
                                val current = components.removeAt(index)
                                components.add(index + 1, current)
                            }
                        }, enabled = index < components.lastIndex, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Move down" else "नीचे करें") }
                        TextButton(onClick = { components.removeAt(index) }, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Remove component" else "कंपोनेंट हटाएँ") }
                    }
                }
                if (components.isEmpty()) Text(if (isEnglishUi) "Your app screen preview will appear here." else "आपकी ऐप स्क्रीन का प्रीव्यू यहाँ दिखाई देगा।")
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { projectImport.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Import JSON" else "JSON इम्पोर्ट करें") }
            OutlinedButton(onClick = {
                val json = encoded.getOrElse { status = it.message ?: if (isEnglishUi) "Project validation failed." else "प्रोजेक्ट सत्यापन विफल।"; return@OutlinedButton }
                store.put("app_builder_project_v1", json).onSuccess { status = if (isEnglishUi) "Project saved to encrypted device storage." else "प्रोजेक्ट डिवाइस की एन्क्रिप्टेड स्टोरेज में सेव हो गया।" }
                    .onFailure { status = (if (isEnglishUi) "Project save failed: " else "प्रोजेक्ट सेव विफल: ") + it.message }
            }, enabled = encoded.isSuccess, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Save on device" else "डिवाइस पर सेव करें") }
            OutlinedButton(onClick = {
                val raw = store.get("app_builder_project_v1").getOrElse { status = it.message ?: if (isEnglishUi) "Project load failed." else "प्रोजेक्ट लोड विफल।"; return@OutlinedButton }
                if (raw.isBlank()) status = if (isEnglishUi) "No saved App Builder project was found." else "कोई सेव किया हुआ App Builder प्रोजेक्ट नहीं मिला।"
                else AppBuilderProjectCodec.decode(raw).onSuccess { saved ->
                    projectName = saved.name
                    screenTitle = saved.screenTitle
                    packageName = saved.packageName
                    components.clear()
                    components.addAll(saved.components)
                    status = if (isEnglishUi) "Encrypted project loaded." else "एन्क्रिप्टेड प्रोजेक्ट लोड हो गया।"
                }.onFailure { status = (if (isEnglishUi) "Saved project is invalid: " else "सेव किया गया प्रोजेक्ट अमान्य है: ") + it.message }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Open saved project" else "सेव प्रोजेक्ट खोलें") }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showCode = !showCode }, modifier = Modifier.fillMaxWidth()) { Text(if (showCode) { if (isEnglishUi) "Hide code" else "कोड छिपाएँ" } else { if (isEnglishUi) "View code" else "कोड देखें" }) }
            Button(onClick = {
                val json = encoded.getOrElse { status = it.message ?: if (isEnglishUi) "Project validation failed." else "प्रोजेक्ट सत्यापन विफल।"; return@Button }
                val source = generated.getOrElse { status = it.message ?: if (isEnglishUi) "Could not generate code." else "कोड जनरेट नहीं हो सका।"; return@Button }
                onExport(json, source)
                jsonExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}.shraddha.json")
            }, enabled = encoded.isSuccess && generated.isSuccess, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Export JSON" else "JSON एक्सपोर्ट करें") }
            OutlinedButton(onClick = {
                generated.getOrElse { status = it.message ?: if (isEnglishUi) "Could not generate code." else "कोड जनरेट नहीं हो सका।"; return@OutlinedButton }
                sourceExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}Screen.kt")
            }, enabled = generated.isSuccess, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Export Kotlin" else "Kotlin एक्सपोर्ट करें") }
            Button(onClick = {
                AppBuilderProjectCodec.generateAndroidProjectFiles(project)
                    .onSuccess { androidProjectExport.launch("${projectName.replace(Regex("[^A-Za-z0-9_-]"), "_")}-AndroidStudio.zip") }
                    .onFailure { status = it.message ?: if (isEnglishUi) "Could not generate Android project." else "Android प्रोजेक्ट जनरेट नहीं हो सका।" }
            }, enabled = AppBuilderProjectCodec.generateAndroidProjectFiles(project).isSuccess, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Export Android ZIP" else "Android ZIP एक्सपोर्ट करें") }
        }
        if (showCode) {
            Text(if (isEnglishUi) "Generated Compose source" else "जनरेट किया गया Compose सोर्स", style = MaterialTheme.typography.titleMedium)
            Text(generated.getOrElse { it.message ?: if (isEnglishUi) "Invalid project" else "अमान्य प्रोजेक्ट" }, style = MaterialTheme.typography.bodySmall)
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
