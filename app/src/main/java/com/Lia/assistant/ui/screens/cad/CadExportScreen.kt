package com.Lia.assistant.ui.screens.cad

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import `in`.shraddha.ai.cad.Cad3dExport
import `in`.shraddha.ai.cad.CadProjectCodec
import `in`.shraddha.ai.cad.CadExportFormat
import `in`.shraddha.ai.cad.CadMesh
import `in`.shraddha.ai.cad.CadMaterial
import `in`.shraddha.ai.cad.CadScene
import `in`.shraddha.ai.cad.CadObjectTransform
import `in`.shraddha.ai.cad.CadSceneObject
import `in`.shraddha.ai.cad.CadSceneProjectCodec
import `in`.shraddha.ai.cad.CadSceneComposer
import `in`.shraddha.ai.cad.CadSceneEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CadExportScreen(navController: NavController) {
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    var mesh by remember { mutableStateOf<CadMesh?>(null) }
    val sceneObjects = remember { mutableStateListOf<CadSceneObject>() }
    var selectedObjectId by remember { mutableStateOf<String?>(null) }
    var objectCounter by remember { mutableIntStateOf(1) }
    var createNextAsNewObject by remember { mutableStateOf(false) }
    var objectPosX by remember { mutableStateOf("0") }
    var objectPosY by remember { mutableStateOf("0") }
    var objectPosZ by remember { mutableStateOf("0") }
    var objectRotX by remember { mutableStateOf("0") }
    var objectRotY by remember { mutableStateOf("0") }
    var objectRotZ by remember { mutableStateOf("0") }
    var objectScaleX by remember { mutableStateOf("1") }
    var objectScaleY by remember { mutableStateOf("1") }
    var objectScaleZ by remember { mutableStateOf("1") }
    val undo = remember { mutableStateListOf<CadScene>() }
    var pendingFormat by remember { mutableStateOf(CadExportFormat.OBJ) }
    var busy by remember { mutableStateOf(false) }
    var modelName by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var c by remember { mutableStateOf("") }
    var snapEnabled by remember { mutableStateOf(false) }
    var snapStep by remember { mutableStateOf("1") }
    var lockMoveX by remember { mutableStateOf(false) }
    var lockMoveY by remember { mutableStateOf(false) }
    var lockMoveZ by remember { mutableStateOf(false) }
    var cameraYaw by remember { mutableStateOf(45f) }
    var materialName by remember { mutableStateOf("") }
    var materialColor by remember { mutableStateOf("") }
    var materialMetallic by remember { mutableStateOf("") }
    var materialRoughness by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (isEnglishUi) "Create a shape or import an OBJ model. Geometry is processed on this device." else "आकृति बनाएँ या OBJ मॉडल इम्पोर्ट करें। ज्योमेट्री इसी डिवाइस पर प्रोसेस होती है।") }
    val composedSceneMesh = remember(sceneObjects.toList(), modelName) {
        CadSceneComposer.compose(CadScene(modelName.ifBlank { "Scene" }, sceneObjects.toList(), selectedObjectId)).getOrNull()
    }

    fun nextObjectId(): String {
        while (sceneObjects.any { it.id == "object$objectCounter" }) objectCounter++
        return "object${objectCounter++}"
    }

    fun syncObjectTransform(item: CadSceneObject) {
        val t = item.transform
        objectPosX = t.positionX.toString(); objectPosY = t.positionY.toString(); objectPosZ = t.positionZ.toString()
        objectRotX = t.rotationX.toString(); objectRotY = t.rotationY.toString(); objectRotZ = t.rotationZ.toString()
        objectScaleX = t.scaleX.toString(); objectScaleY = t.scaleY.toString(); objectScaleZ = t.scaleZ.toString()
    }

    fun recordUndoSnapshot() {
        undo.add(CadScene(modelName.ifBlank { "Scene" }, sceneObjects.toList(), selectedObjectId))
        if (undo.size > 30) undo.removeAt(0)
    }

    fun applyEdit(result: Result<CadMesh>) {
        result.onSuccess { next ->
            val selected = sceneObjects.firstOrNull { it.id == selectedObjectId }
            if (selected?.locked == true) {
                status = if (isEnglishUi) "This object is locked. Unlock it before editing." else "यह ऑब्जेक्ट लॉक है। बदलाव करने से पहले इसे अनलॉक करें।"
                return@onSuccess
            }
            if ((selected == null || createNextAsNewObject) && sceneObjects.size >= 256) {
                status = if (isEnglishUi) "A CAD scene can contain at most 256 objects." else "एक CAD सीन में अधिकतम 256 ऑब्जेक्ट हो सकते हैं।"
                return@onSuccess
            }
            recordUndoSnapshot()
            mesh = next
            if (selected == null || createNextAsNewObject) {
                val id = nextObjectId()
                val item = CadSceneObject(id, next.name.ifBlank { "Object" }, next,
                    parentId = if (createNextAsNewObject) selectedObjectId else null)
                sceneObjects.add(item)
                selectedObjectId = id
                syncObjectTransform(item)
                createNextAsNewObject = false
            } else {
                val updated = CadSceneEditor.replaceMesh(
                    CadScene("Scene", sceneObjects.toList(), selectedObjectId), selected.id, next
                )
                updated.onSuccess { scene ->
                    sceneObjects.clear(); sceneObjects.addAll(scene.objects)
                }.onFailure { status = it.message ?: if (isEnglishUi) "Could not update the selected object." else "चुने गए ऑब्जेक्ट को अपडेट नहीं किया जा सका।"; return@onSuccess }
            }
            status = if (isEnglishUi) "Model updated: ${next.vertices.size} vertices • ${next.triangles.size} triangles." else "मॉडल अपडेट: ${next.vertices.size} वर्टिस • ${next.triangles.size} ट्रायंगल।"
        }.onFailure { status = if (isEnglishUi) "CAD operation failed: ${it.localizedMessage ?: "Invalid dimensions"}" else "CAD प्रक्रिया विफल: ${it.localizedMessage ?: "अमान्य माप"}" }
    }

    fun selectObject(id: String, clearUndo: Boolean = true) {
        val item = sceneObjects.firstOrNull { it.id == id } ?: return
        selectedObjectId = id
        mesh = item.mesh
        modelName = item.name
        syncObjectTransform(item)
        if (clearUndo) undo.clear()
        status = if (isEnglishUi) "${item.name} selected." else "${item.name} चुना गया।"
    }

    fun duplicateAsChild() {
        val current = mesh ?: run { status = if (isEnglishUi) "Create or import a model first." else "पहले मॉडल बनाएँ या इम्पोर्ट करें।"; return }
        val parent = selectedObjectId
        val id = nextObjectId()
        val item = CadSceneObject(id, "${current.name} Copy", current.copy(name = "${current.name} Copy"), parentId = parent)
        recordUndoSnapshot()
        CadSceneEditor.addObject(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item)
            .onSuccess { scene ->
                sceneObjects.clear(); sceneObjects.addAll(scene.objects)
                selectObject(id, clearUndo = false)
                status = if (isEnglishUi) "Child object ${item.name} added." else "चाइल्ड ऑब्जेक्ट ${item.name} जोड़ा गया।"
            }.onFailure { status = it.message ?: if (isEnglishUi) "Could not add object." else "ऑब्जेक्ट नहीं जोड़ा जा सका।" }
    }

    fun removeObject(id: String) {
        recordUndoSnapshot()
        CadSceneEditor.removeSubtree(CadScene("Scene", sceneObjects.toList(), selectedObjectId), id)
            .onSuccess { scene ->
                sceneObjects.clear(); sceneObjects.addAll(scene.objects)
                selectedObjectId = scene.selectedObjectId
                mesh = selectedObjectId?.let { selected -> scene.objects.firstOrNull { it.id == selected }?.mesh }
                selectedObjectId?.let { selected -> scene.objects.firstOrNull { it.id == selected }?.let(::syncObjectTransform) }
                modelName = mesh?.name.orEmpty()
                status = if (isEnglishUi) "Object and its children removed." else "ऑब्जेक्ट और उसके चाइल्ड हटा दिए गए।"
            }.onFailure { status = it.message ?: if (isEnglishUi) "Could not remove object." else "ऑब्जेक्ट हटाया नहीं जा सका।" }
    }

    fun snapDelta(value: Double): Double {
        if (!snapEnabled) return value
        val step = snapStep.toDoubleOrNull() ?: return Double.NaN
        if (!step.isFinite() || step <= 0.0) return Double.NaN
        return kotlin.math.round(value / step) * step
    }

    fun values(): Triple<Double, Double, Double>? {
        val x = a.toDoubleOrNull(); val y = b.toDoubleOrNull(); val z = c.toDoubleOrNull()
        if (x == null || y == null || z == null || listOf(x, y, z).any { !it.isFinite() }) {
            status = if (isEnglishUi) "Enter valid finite numeric dimensions." else "सही और सीमित संख्यात्मक माप दर्ज करें।"
            return null
        }
        return Triple(x, y, z)
    }

    fun applyMaterial() {
        val selected = mesh ?: run { status = if (isEnglishUi) "Create or import a model first." else "पहले मॉडल बनाएँ या इम्पोर्ट करें।"; return }
        val color = materialColor.trim().removePrefix("#").toLongOrNull(16)
        val metallic = materialMetallic.toDoubleOrNull()
        val roughness = materialRoughness.toDoubleOrNull()
        if (color == null || materialColor.trim().removePrefix("#").length != 8 ||
            metallic == null || roughness == null) {
            status = if (isEnglishUi) "Enter an 8-digit ARGB color and valid metallic/roughness values." else "8-अंकों का ARGB रंग और मेटैलिक/रफ़नेस के सही मान दर्ज करें।"
            return
        }
        val material = CadMaterial(materialName.trim().ifBlank { "Material" }, color, metallic, roughness)
        val updated = selected.copy(
            materials = listOf(material),
            faceMaterialIndices = List(selected.triangles.size) { 0 }
        )
        applyEdit(Cad3dExport.validate(updated).map { updated })
    }

    val saveScene = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val scene = CadScene(modelName.ifBlank { "Scene" }, sceneObjects.toList(), selectedObjectId)
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    CadSceneProjectCodec.encode(scene).fold(
                        onSuccess = { json -> runCatching {
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                                ?: error("Could not write CAD scene.")
                        } },
                        onFailure = { Result.failure(it) }
                    )
                }
                result.onSuccess { status = if (isEnglishUi) "Multi-object CAD scene saved." else "मल्टी-ऑब्जेक्ट CAD सीन सेव हो गया।" }
                    .onFailure { status = if (isEnglishUi) "Scene save failed: ${it.localizedMessage ?: "Storage error"}" else "सीन सेव विफल: ${it.localizedMessage ?: "स्टोरेज त्रुटि"}" }
                busy = false
            }
        }
    }

    val openScene = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open CAD scene.")
                        val raw = input.bufferedReader(Charsets.UTF_8).use { reader ->
                            val output = StringBuilder()
                            val buffer = CharArray(16 * 1024)
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(output.length + count <= 16 * 1024 * 1024) { "CAD scene exceeds 16 MiB." }
                                output.append(buffer, 0, count)
                            }
                            output.toString()
                        }
                        CadSceneProjectCodec.decode(raw).getOrThrow()
                    }
                }
                result.onSuccess { scene ->
                    sceneObjects.clear(); sceneObjects.addAll(scene.objects)
                    selectedObjectId = scene.selectedObjectId ?: scene.objects.firstOrNull()?.id
                    mesh = selectedObjectId?.let { id -> scene.objects.firstOrNull { it.id == id }?.mesh }
                    selectedObjectId?.let { id -> scene.objects.firstOrNull { it.id == id }?.let(::syncObjectTransform) }
                    modelName = scene.name
                    objectCounter = scene.objects.size + 1
                    undo.clear()
                    status = if (isEnglishUi) "Scene loaded with ${scene.objects.size} objects." else "${scene.objects.size} ऑब्जेक्ट वाला सीन लोड हुआ।"
                }.onFailure { status = if (isEnglishUi) "Scene load failed: ${it.localizedMessage ?: "Invalid scene"}" else "सीन लोड विफल: ${it.localizedMessage ?: "अमान्य सीन"}" }
                busy = false
            }
        }
    }

    val openProject = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val input = context.contentResolver.openInputStream(uri) ?: error("Could not open CAD project.")
                        val raw = input.use { stream ->
                            val output = StringBuilder()
                            val buffer = ByteArray(32 * 1024)
                            var total = 0
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 16 * 1024 * 1024) { "CAD project exceeds 16 MiB." }
                                output.append(String(buffer, 0, count, Charsets.UTF_8))
                            }
                            output.toString()
                        }
                        CadProjectCodec.decode(raw).getOrThrow()
                    }
                }
                result.onSuccess {
                    undo.clear(); mesh = it; modelName = it.name
                    sceneObjects.clear()
                    val id = nextObjectId()
                    sceneObjects.add(CadSceneObject(id, it.name.ifBlank { "Imported Model" }, it))
                    selectedObjectId = id
                    status = if (isEnglishUi) "CAD project loaded as a scene object: ${it.vertices.size} vertices, ${it.triangles.size} triangles." else "CAD प्रोजेक्ट सीन ऑब्जेक्ट के रूप में लोड हुआ: ${it.vertices.size} वर्टिस, ${it.triangles.size} ट्रायंगल।"
                }
                    .onFailure { status = if (isEnglishUi) "CAD project load failed: ${it.localizedMessage ?: "Invalid project"}" else "CAD प्रोजेक्ट लोड विफल: ${it.localizedMessage ?: "अमान्य प्रोजेक्ट"}" }
                busy = false
            }
        }
    }

    val saveProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val selected = mesh
            if (selected == null) status = if (isEnglishUi) "Create or import a model first." else "पहले मॉडल बनाएँ या इम्पोर्ट करें।"
            else {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val json = CadProjectCodec.encode(selected).getOrThrow()
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                                ?: error("Could not write CAD project file.")
                        }
                    }
                    result.onSuccess { status = "Editable CAD project saved as JSON." }
                        .onFailure { status = if (isEnglishUi) "CAD project save failed: ${it.localizedMessage ?: "Storage error"}" else "CAD प्रोजेक्ट सेव विफल: ${it.localizedMessage ?: "स्टोरेज त्रुटि"}" }
                    busy = false
                }
            }
        }
    }

    val openObj = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val source = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val out = StringBuilder()
                            val buffer = CharArray(16 * 1024)
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(out.length + count <= 64 * 1024 * 1024) { "OBJ file exceeds the 64 MiB limit." }
                                out.append(buffer, 0, count)
                            }
                            out.toString()
                        } ?: error("Could not open selected OBJ file.")
                        Cad3dExport.parseObj(source, "Imported Model").getOrThrow()
                    }
                }
                result.onSuccess {
                    if (sceneObjects.size >= 256) {
                        status = if (isEnglishUi) "A CAD scene can contain at most 256 objects." else "एक CAD सीन में अधिकतम 256 ऑब्जेक्ट हो सकते हैं।"
                        return@onSuccess
                    }
                    recordUndoSnapshot()
                    mesh = it
                    val id = nextObjectId()
                    val imported = CadSceneObject(id, it.name.ifBlank { "Imported Model" }, it)
                    sceneObjects.add(imported)
                    selectedObjectId = id
                    syncObjectTransform(imported)
                    modelName = it.name
                    status = if (isEnglishUi) "OBJ imported as object $id: ${it.vertices.size} vertices and ${it.triangles.size} triangles." else "OBJ इम्पोर्ट होकर ऑब्जेक्ट $id बना: ${it.vertices.size} वर्टिस और ${it.triangles.size} ट्रायंगल।"
                }
                    .onFailure { status = if (isEnglishUi) "Import failed: ${it.localizedMessage ?: "Invalid OBJ file"}" else "इम्पोर्ट विफल: ${it.localizedMessage ?: "अमान्य OBJ फ़ाइल"}" }
                busy = false
            }
        }
    }

    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val selected = if (sceneObjects.isNotEmpty()) composedSceneMesh else mesh
            if (selected == null) status = if (sceneObjects.isNotEmpty()) if (isEnglishUi) "There are no visible objects to export." else "एक्सपोर्ट करने के लिए कोई दिखाई देने वाला ऑब्जेक्ट नहीं है।" else if (isEnglishUi) "Create or import a model first." else "पहले मॉडल बनाएँ या इम्पोर्ट करें।"
            else {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val content = when (pendingFormat) {
                                CadExportFormat.OBJ -> Cad3dExport.toObj(selected)
                                CadExportFormat.STL -> Cad3dExport.toAsciiStl(selected)
                                CadExportFormat.PLY -> Cad3dExport.toAsciiPly(selected)
                            }
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                                ?: error(if (isEnglishUi) "Could not write to the selected destination." else "चुनी गई जगह पर फ़ाइल नहीं लिखी जा सकी।")
                            content.length
                        }
                    }
                    result.onSuccess { status = if (isEnglishUi) "Export complete: ${selected.vertices.size} vertices, ${selected.triangles.size} faces (${it} characters)." else "एक्सपोर्ट पूरा: ${selected.vertices.size} वर्टिस, ${selected.triangles.size} फेस (${it} अक्षर)।" }
                        .onFailure { status = if (isEnglishUi) "Export failed: ${it.localizedMessage ?: "Storage error"}" else "एक्सपोर्ट विफल: ${it.localizedMessage ?: "स्टोरेज त्रुटि"}" }
                    busy = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }) { Text(if (isEnglishUi) "Back" else "वापस") }
            Text(if (isEnglishUi) "CAD / 3D Studio" else "CAD / 3D स्टूडियो", modifier = Modifier.weight(1f).padding(top = 12.dp))
        }
        Text(if (isEnglishUi) "Local parametric mesh creation • OBJ import • OBJ / STL / PLY export" else "लोकल पैरामीट्रिक मेश निर्माण • OBJ इम्पोर्ट • OBJ / STL / PLY एक्सपोर्ट")
        OutlinedTextField(value = modelName, onValueChange = { modelName = it.take(80) }, placeholder = { Text(if (isEnglishUi) "Model name" else "मॉडल का नाम") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                mesh?.let { current ->
            Cad3dExport.measure(current).onSuccess { dimensions ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (isEnglishUi) "Live Dimensions" else "लाइव माप", style = MaterialTheme.typography.titleMedium)
                        Text(if (isEnglishUi) "Width: ${dimensions.width} • Height: ${dimensions.height} • Depth: ${dimensions.depth}" else "चौड़ाई: ${dimensions.width} • ऊँचाई: ${dimensions.height} • गहराई: ${dimensions.depth}")
                        Text(if (isEnglishUi) "Center: X ${dimensions.centerX} • Y ${dimensions.centerY} • Z ${dimensions.centerZ}" else "केंद्र: X ${dimensions.centerX} • Y ${dimensions.centerY} • Z ${dimensions.centerZ}")
                        Text(if (isEnglishUi) "Bounds follow the model axes and update automatically after edits." else "मॉडल के अक्षों के अनुसार सीमाएँ; बदलाव के बाद अपने-आप अपडेट होंगी।", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Text(if (isEnglishUi) "1. Create a Base Shape" else "1. मूल आकृति बनाएँ")
                Text(if (isEnglishUi) "Dimensions: width/radius • height • depth (model units)" else "माप: चौड़ाई/त्रिज्या • ऊँचाई • गहराई (मॉडल यूनिट)")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(checked = createNextAsNewObject, onCheckedChange = { createNextAsNewObject = it }, enabled = !busy)
                    Text(if (isEnglishUi) "Create the next shape as a new object" else "अगली आकृति को नए ऑब्जेक्ट के रूप में बनाएँ")
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(a, { a = it.take(16) }, placeholder = { Text(if (isEnglishUi) "Width / radius" else "चौड़ाई / त्रिज्या") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(b, { b = it.take(16) }, placeholder = { Text(if (isEnglishUi) "Height" else "ऊँचाई") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(c, { c = it.take(16) }, placeholder = { Text(if (isEnglishUi) "Depth" else "गहराई") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { values()?.let { (x,y,z) -> applyEdit(Cad3dExport.createBox(modelName.ifBlank { "Model" }, x,y,z)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Box" else "बॉक्स") }
                    Button(onClick = { values()?.let { (r,h,_) -> applyEdit(Cad3dExport.createCylinder(modelName.ifBlank { "Model" }, r,h)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Cylinder" else "सिलेंडर") }
                    Button(onClick = { values()?.let { (r,_,_) -> applyEdit(Cad3dExport.createSphere(modelName.ifBlank { "Model" }, r)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Sphere" else "गोला") }
                    Button(onClick = { values()?.let { (r,h,_) -> applyEdit(Cad3dExport.createCone(modelName.ifBlank { "Model" }, r,h)) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Cone" else "शंकु") }
                }
                OutlinedButton(onClick = { openObj.launch(arrayOf("text/*", "application/octet-stream", "model/obj")) }, enabled = !busy) { Text(if (isEnglishUi) "Import OBJ" else "OBJ इम्पोर्ट करें") }
                OutlinedButton(onClick = { openProject.launch(arrayOf("application/json", "text/json", "text/plain")) }, enabled = !busy) { Text(if (isEnglishUi) "Open Single-Mesh Project" else "सिंगल-मेश प्रोजेक्ट खोलें") }
                OutlinedButton(onClick = { saveProject.launch("${modelName.ifBlank { "shraddha_model" }}.shraddha-cad.json") }, enabled = mesh != null && !busy) { Text(if (isEnglishUi) "Save Single-Mesh Project" else "सिंगल-मेश प्रोजेक्ट सेव करें") }
                OutlinedButton(onClick = { openScene.launch(arrayOf("application/json", "text/json", "text/plain")) }, enabled = !busy) { Text(if (isEnglishUi) "Open Scene" else "सीन खोलें") }
                OutlinedButton(onClick = { saveScene.launch("${modelName.ifBlank { "shraddha_scene" }}.shraddha-scene.json") }, enabled = sceneObjects.isNotEmpty() && !busy) { Text(if (isEnglishUi) "Save Scene" else "सीन सेव करें") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "Object Hierarchy • ${sceneObjects.size} objects" else "ऑब्जेक्ट संरचना • ${sceneObjects.size} ऑब्जेक्ट", style = MaterialTheme.typography.titleMedium)
                if (sceneObjects.isEmpty()) Text(if (isEnglishUi) "Create a base shape or import an OBJ to add the first object." else "पहला ऑब्जेक्ट जोड़ने के लिए मूल आकृति बनाएँ या OBJ इम्पोर्ट करें।")
                sceneObjects.forEach { item ->
                    Card(colors = CardDefaults.cardColors(
                        containerColor = if (item.id == selectedObjectId) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                    )) {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                RadioButton(selected = item.id == selectedObjectId, onClick = { selectObject(item.id) })
                                OutlinedTextField(
                                    value = item.name,
                                    onValueChange = { newName ->
                                        CadSceneEditor.rename(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item.id, newName.take(80))
                                            .onSuccess { scene ->
                                                sceneObjects.clear(); sceneObjects.addAll(scene.objects)
                                                undo.clear()
                                                if (selectedObjectId == item.id) modelName = newName.take(80)
                                            }.onFailure { status = it.message ?: if (isEnglishUi) "Rename failed." else "नाम बदलना विफल।" }
                                    },
                                    enabled = !item.locked,
                                    placeholder = { Text(if (item.parentId == null) { if (isEnglishUi) "Root object" else "मुख्य ऑब्जेक्ट" } else if (isEnglishUi) "Child of ${item.parentId}" else "${item.parentId} का चाइल्ड") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                            }
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    CadSceneEditor.setVisible(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item.id, !item.visible)
                                        .onSuccess { scene -> sceneObjects.clear(); sceneObjects.addAll(scene.objects); undo.clear() }
                                        .onFailure { status = it.message ?: if (isEnglishUi) "Visibility update failed." else "दृश्यता अपडेट विफल।" }
                                }, modifier = Modifier.fillMaxWidth()) { Text(if (item.visible) { if (isEnglishUi) "Hide Object" else "ऑब्जेक्ट छिपाएँ" } else { if (isEnglishUi) "Show Object" else "ऑब्जेक्ट दिखाएँ" }) }
                                TextButton(onClick = {
                                    CadSceneEditor.setLocked(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item.id, !item.locked)
                                        .onSuccess { scene -> sceneObjects.clear(); sceneObjects.addAll(scene.objects); undo.clear() }
                                        .onFailure { status = it.message ?: if (isEnglishUi) "Lock state update failed." else "लॉक स्थिति अपडेट विफल।" }
                                }, modifier = Modifier.fillMaxWidth()) { Text(if (item.locked) { if (isEnglishUi) "Unlock" else "अनलॉक करें" } else { if (isEnglishUi) "Lock" else "लॉक करें" }) }
                            }
                            var parentMenuOpen by remember(item.id) { mutableStateOf(false) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box {
                                    OutlinedButton(onClick = { parentMenuOpen = true }, enabled = !item.locked) { Text(if (isEnglishUi) "Choose Parent" else "पैरेंट चुनें") }
                                    DropdownMenu(expanded = parentMenuOpen, onDismissRequest = { parentMenuOpen = false }) {
                                        DropdownMenuItem(text = { Text(if (isEnglishUi) "No parent (root object)" else "कोई पैरेंट नहीं (मुख्य ऑब्जेक्ट)") }, onClick = {
                                            CadSceneEditor.reparent(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item.id, null)
                                                .onSuccess { scene -> sceneObjects.clear(); sceneObjects.addAll(scene.objects); undo.clear() }
                                                .onFailure { status = it.message ?: if (isEnglishUi) "Changing parent failed." else "पैरेंट बदलना विफल।" }
                                            parentMenuOpen = false
                                        })
                                        sceneObjects.filter { it.id != item.id }.forEach { candidate ->
                                            DropdownMenuItem(text = { Text(candidate.name) }, onClick = {
                                                CadSceneEditor.reparent(CadScene("Scene", sceneObjects.toList(), selectedObjectId), item.id, candidate.id)
                                                    .onSuccess { scene -> sceneObjects.clear(); sceneObjects.addAll(scene.objects); undo.clear() }
                                                    .onFailure { status = it.message ?: if (isEnglishUi) "Changing parent failed." else "पैरेंट बदलना विफल।" }
                                                parentMenuOpen = false
                                            })
                                        }
                                    }
                                }
                                OutlinedButton(onClick = { removeObject(item.id) }) { Text(if (isEnglishUi) "Delete" else "हटाएँ") }
                            }
                        }
                    }
                }
                sceneObjects.firstOrNull { it.id == selectedObjectId }?.let { active ->
                    HorizontalDivider()
                    Text(if (isEnglishUi) "Selected Object Transform" else "चुने गए ऑब्जेक्ट का रूपांतरण", style = MaterialTheme.typography.titleSmall)
                    Text(if (isEnglishUi) "Position" else "स्थिति")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(objectPosX, { objectPosX = it.take(16) }, placeholder = { Text("X") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectPosY, { objectPosY = it.take(16) }, placeholder = { Text("Y") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectPosZ, { objectPosZ = it.take(16) }, placeholder = { Text("Z") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                    }
                    Text(if (isEnglishUi) "Rotation (degrees)" else "घुमाव (डिग्री)")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(objectRotX, { objectRotX = it.take(16) }, placeholder = { Text("X°") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectRotY, { objectRotY = it.take(16) }, placeholder = { Text("Y°") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectRotZ, { objectRotZ = it.take(16) }, placeholder = { Text("Z°") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                    }
                    Text(if (isEnglishUi) "Scale" else "स्केल")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(objectScaleX, { objectScaleX = it.take(16) }, placeholder = { Text("X") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectScaleY, { objectScaleY = it.take(16) }, placeholder = { Text("Y") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                        OutlinedTextField(objectScaleZ, { objectScaleZ = it.take(16) }, placeholder = { Text("Z") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !active.locked)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = {
                            val values = listOf(objectPosX, objectPosY, objectPosZ, objectRotX, objectRotY, objectRotZ, objectScaleX, objectScaleY, objectScaleZ).map { it.toDoubleOrNull() }
                            if (values.any { it == null || !it.isFinite() }) {
                                status = if (isEnglishUi) "Enter valid numeric values for the transform." else "ट्रांसफ़ॉर्म के लिए सही संख्यात्मक मान दर्ज करें।"
                            } else {
                                val v = values.map { it!! }
                                val transform = CadObjectTransform(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8])
                                CadSceneEditor.setTransform(CadScene("Scene", sceneObjects.toList(), selectedObjectId), active.id, transform)
                                    .onSuccess { scene -> sceneObjects.clear(); sceneObjects.addAll(scene.objects); undo.clear(); status = if (isEnglishUi) "Object transform applied." else "ऑब्जेक्ट ट्रांसफ़ॉर्म लागू हो गया।" }
                                    .onFailure { status = it.message ?: if (isEnglishUi) "Transform update failed." else "ट्रांसफ़ॉर्म अपडेट विफल।" }
                            }
                        }, enabled = !active.locked && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Apply Transform" else "ट्रांसफ़ॉर्म लागू करें") }
                        OutlinedButton(onClick = { syncObjectTransform(active) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Reset Fields" else "फ़ील्ड रीसेट करें") }
                    }
                }
                OutlinedButton(onClick = { duplicateAsChild() }, enabled = mesh != null && !busy && sceneObjects.size < 256) {
                    Text(if (isEnglishUi) "Add selected mesh as a child object" else "चुने गए मेश को चाइल्ड ऑब्जेक्ट के रूप में जोड़ें")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "2. Transform Selected Model" else "2. चुने गए मॉडल को ट्रांसफ़ॉर्म करें")
                Text(if (isEnglishUi) "A/B/C fields provide X/Y/Z position, scale factors, or rotation angles." else "A/B/C फ़ील्ड X/Y/Z स्थान, स्केल फ़ैक्टर या घुमाव कोण के इनपुट के रूप में काम करते हैं।")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(if (isEnglishUi) "Grid snap for movement" else "मूव के लिए ग्रिड स्नैप", modifier = Modifier.weight(1f))
                        Switch(checked = snapEnabled, onCheckedChange = { snapEnabled = it }, enabled = !busy)
                    }
                    OutlinedTextField(value = snapStep, onValueChange = { snapStep = it.take(12) }, placeholder = { Text(if (isEnglishUi) "Grid step" else "ग्रिड स्टेप") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Text(if (isEnglishUi) "Movement Axis Locks" else "मूव अक्ष सीमाएँ")
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = lockMoveX, onCheckedChange = { lockMoveX = it }, enabled = !busy)
                        Text(if (isEnglishUi) "Lock X" else "X लॉक करें")
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = lockMoveY, onCheckedChange = { lockMoveY = it }, enabled = !busy)
                        Text(if (isEnglishUi) "Lock Y" else "Y लॉक करें")
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = lockMoveZ, onCheckedChange = { lockMoveZ = it }, enabled = !busy)
                        Text(if (isEnglishUi) "Lock Z" else "Z लॉक करें")
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = {
                        val delta = values() ?: return@OutlinedButton
                        val dx = if (lockMoveX) 0.0 else snapDelta(delta.first)
                        val dy = if (lockMoveY) 0.0 else snapDelta(delta.second)
                        val dz = if (lockMoveZ) 0.0 else snapDelta(delta.third)
                        if (listOf(dx, dy, dz).any { !it.isFinite() }) {
                            status = if (isEnglishUi) "Enter a valid grid step greater than zero for movement." else "मूव के लिए ग्रिड स्टेप सही और शून्य से बड़ा दर्ज करें।"
                        } else {
                            mesh?.let { applyEdit(Cad3dExport.translate(it, dx, dy, dz)) }
                        }
                    }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Move XYZ" else "XYZ मूव करें") }
                    OutlinedButton(onClick = {
                        val scale = values() ?: return@OutlinedButton
                        if (listOf(scale.first, scale.second, scale.third).any { it <= 0.0 }) {
                            status = if (isEnglishUi) "All three XYZ scale values must be greater than zero." else "XYZ स्केल के तीनों मान शून्य से बड़े होने चाहिए।"
                        } else {
                            mesh?.let { applyEdit(Cad3dExport.scale(it, scale.first, scale.second, scale.third)) }
                        }
                    }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Scale XYZ" else "XYZ स्केल करें") }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf('X','Y','Z').forEach { axis ->
                        OutlinedButton(onClick = {
                            val degrees = a.toDoubleOrNull()
                            if (degrees == null || !degrees.isFinite()) {
                                status = if (isEnglishUi) "Enter a valid rotation angle in field A." else "घुमाने के लिए A फ़ील्ड में सही कोण दर्ज करें।"
                            } else {
                                mesh?.let { applyEdit(Cad3dExport.rotate(it, axis, degrees)) }
                            }
                        }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Rotate around $axis axis" else "$axis अक्ष पर घुमाएँ") }
                    }
                    OutlinedButton(onClick = {
                        if (undo.isNotEmpty()) {
                            val previous = undo.removeAt(undo.lastIndex)
                            sceneObjects.clear()
                            sceneObjects.addAll(previous.objects)
                            selectedObjectId = previous.selectedObjectId
                            mesh = selectedObjectId?.let { id -> previous.objects.firstOrNull { it.id == id }?.mesh }
                            modelName = previous.name
                            selectedObjectId?.let { id ->
                                previous.objects.firstOrNull { it.id == id }?.let(::syncObjectTransform)
                            }
                            status = if (isEnglishUi) "Previous CAD operation undone." else "पिछली CAD प्रक्रिया पूर्ववत की गई।"
                        }
                    }, enabled = undo.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isEnglishUi) "Undo" else "पूर्ववत करें") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "3. Material Editor" else "3. मटेरियल एडिटर")
                Text(if (isEnglishUi) "Set the surface appearance for each face of the selected mesh." else "चुने गए मेश के हर फेस की सतह का रूप तय करें।")
                OutlinedTextField(
                    value = materialName, onValueChange = { materialName = it.take(64) },
                    placeholder = { Text(if (isEnglishUi) "Material name" else "मटेरियल का नाम") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                OutlinedTextField(
                    value = materialColor, onValueChange = { materialColor = it.filter { ch -> ch.isDigit() || ch.lowercaseChar() in 'a'..'f' }.take(8).uppercase() },
                    placeholder = { Text(if (isEnglishUi) "ARGB color (8 hex digits)" else "ARGB रंग (8 हेक्स अंक)") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = materialMetallic, onValueChange = { materialMetallic = it.take(8) },
                        placeholder = { Text(if (isEnglishUi) "Metallic 0–1" else "मेटैलिक 0–1") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                    )
                    OutlinedTextField(
                        value = materialRoughness, onValueChange = { materialRoughness = it.take(8) },
                        placeholder = { Text(if (isEnglishUi) "Roughness 0–1" else "रफ़नेस 0–1") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                    )
                }
                Button(onClick = { applyMaterial() }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isEnglishUi) "Apply Material to Model" else "मॉडल पर मटेरियल लागू करें")
                }
                mesh?.let { current ->
                    Text(if (isEnglishUi) "Materials: ${current.materials.size} • Assigned faces: ${current.faceMaterialIndices.count { it >= 0 }}" else "मटेरियल: ${current.materials.size} • असाइन किए गए फेस: ${current.faceMaterialIndices.count { it >= 0 }}")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (isEnglishUi) "4. Model Inspection" else "4. मॉडल निरीक्षण")
                val current = if (sceneObjects.isNotEmpty()) composedSceneMesh else mesh
                if (current == null) Text(if (sceneObjects.isNotEmpty()) { if (isEnglishUi) "There are no visible objects in this scene." else "इस सीन में कोई दिखाई देने वाला ऑब्जेक्ट नहीं है।" } else { if (isEnglishUi) "No model is loaded." else "कोई मॉडल लोड नहीं है।" })
                else {
                    Text(if (isEnglishUi) "Rotate Camera / View" else "कैमरा घुमाएँ / दृश्य रोटेशन")
                    Slider(value = cameraYaw, onValueChange = { cameraYaw = it }, valueRange = 0f..360f)
                    CadMeshPreview(current, cameraYaw)
                    Text(if (isEnglishUi) "Name: ${current.name}" else "नाम: ${current.name}")
                    Text(if (isEnglishUi) "Vertices: ${current.vertices.size}" else "वर्टिस: ${current.vertices.size}")
                    Text(if (isEnglishUi) "Triangles: ${current.triangles.size}" else "ट्रायंगल: ${current.triangles.size}")
                    val xs = current.vertices.map { it.x }; val ys = current.vertices.map { it.y }; val zs = current.vertices.map { it.z }
                    Text(if (isEnglishUi) "X bounds: ${"%.3f".format(xs.minOrNull())} … ${"%.3f".format(xs.maxOrNull())}" else "X सीमा: ${"%.3f".format(xs.minOrNull())} … ${"%.3f".format(xs.maxOrNull())}")
                    Text(if (isEnglishUi) "Y bounds: ${"%.3f".format(ys.minOrNull())} … ${"%.3f".format(ys.maxOrNull())}" else "Y सीमा: ${"%.3f".format(ys.minOrNull())} … ${"%.3f".format(ys.maxOrNull())}")
                    Text(if (isEnglishUi) "Z bounds: ${"%.3f".format(zs.minOrNull())} … ${"%.3f".format(zs.maxOrNull())}" else "Z सीमा: ${"%.3f".format(zs.minOrNull())} … ${"%.3f".format(zs.maxOrNull())}")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isEnglishUi) "5. Export" else "5. एक्सपोर्ट")
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    CadExportFormat.values().forEach { format ->
                        if (pendingFormat == format) Button(onClick = { pendingFormat = format }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(format.extension.uppercase()) }
                        else OutlinedButton(onClick = { pendingFormat = format }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(format.extension.uppercase()) }
                    }
                }
                Button(onClick = { saveExport.launch("${modelName.ifBlank { "shraddha_model" }}.${pendingFormat.extension}") }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isEnglishUi) "Export ${pendingFormat.extension.uppercase()}" else "${pendingFormat.extension.uppercase()} एक्सपोर्ट करें")
                }
            }
        }
        if (busy) CircularProgressIndicator()
        Text(status)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CadMeshPreview(mesh: CadMesh, yawDegrees: Float) {
    Canvas(Modifier.fillMaxWidth().height(240.dp)) {
        if (mesh.vertices.isEmpty()) return@Canvas
        val yaw = Math.toRadians(yawDegrees.toDouble())
        val cosYaw = kotlin.math.cos(yaw)
        val sinYaw = kotlin.math.sin(yaw)
        val projected = mesh.vertices.map { vertex ->
            val rotatedX = vertex.x * cosYaw + vertex.z * sinYaw
            val rotatedZ = -vertex.x * sinYaw + vertex.z * cosYaw
            Offset((rotatedX - rotatedZ).toFloat() * 0.7071f, (rotatedX + rotatedZ).toFloat() * 0.3535f - vertex.y.toFloat() * 0.866f)
        }
        val minX = projected.minOf { it.x }
        val maxX = projected.maxOf { it.x }
        val minY = projected.minOf { it.y }
        val maxY = projected.maxOf { it.y }
        val spanX = (maxX - minX).coerceAtLeast(0.001f)
        val spanY = (maxY - minY).coerceAtLeast(0.001f)
        val scale = minOf((size.width - 32f) / spanX, (size.height - 32f) / spanY)
        val offsetX = (size.width - spanX * scale) / 2f - minX * scale
        val offsetY = (size.height - spanY * scale) / 2f - minY * scale
        val points = projected.map { Offset(offsetX + it.x * scale, offsetY + it.y * scale) }
        mesh.triangles.forEachIndexed { index, face ->
            val p1 = points[face.a]
            val p2 = points[face.b]
            val p3 = points[face.c]
            val materialIndex = mesh.faceMaterialIndices.getOrNull(index) ?: -1
            val stroke = mesh.materials.getOrNull(materialIndex)?.let { Color(it.colorArgb.toInt()) }
                ?: Color(0xFF75C9FF)
            drawLine(stroke, p1, p2, strokeWidth = 1.6f)
            drawLine(stroke, p2, p3, strokeWidth = 1.6f)
            drawLine(stroke, p3, p1, strokeWidth = 1.6f)
        }
    }
}
