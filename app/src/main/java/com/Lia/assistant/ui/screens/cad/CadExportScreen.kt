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
import `in`.shraddha.ai.cad.CadProjectCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CadExportScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mesh by remember { mutableStateOf<CadMesh?>(null) }
    val undo = remember { mutableStateListOf<CadMesh>() }
    var pendingFormat by remember { mutableStateOf(CadExportFormat.OBJ) }
    var busy by remember { mutableStateOf(false) }
    var modelName by remember { mutableStateOf("My Model") }
    var a by remember { mutableStateOf("100") }
    var b by remember { mutableStateOf("100") }
    var c by remember { mutableStateOf("100") }
    var snapEnabled by remember { mutableStateOf(false) }
    var snapStep by remember { mutableStateOf("1") }
    var status by remember { mutableStateOf("Create a primitive or import an OBJ model. Geometry stays on this device.") }

    fun applyEdit(result: Result<CadMesh>) {
        result.onSuccess { next ->
            mesh?.let { undo.add(it) }
            if (undo.size > 30) undo.removeAt(0)
            mesh = next
            status = "Model updated: ${next.vertices.size} vertices • ${next.triangles.size} triangles."
        }.onFailure { status = "CAD operation failed: ${it.localizedMessage ?: "Invalid dimensions"}" }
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
            status = "Enter valid finite numeric dimensions."
            return null
        }
        return Triple(x, y, z)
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
                result.onSuccess { undo.clear(); mesh = it; modelName = it.name; status = "CAD project loaded: ${it.vertices.size} vertices, ${it.triangles.size} triangles." }
                    .onFailure { status = "CAD project load failed: ${it.localizedMessage ?: "invalid project"}" }
                busy = false
            }
        }
    }

    val saveProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val selected = mesh
            if (selected == null) status = "Create or import a model first."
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
                        .onFailure { status = "CAD project save failed: ${it.localizedMessage ?: "storage error"}" }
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
                result.onSuccess { undo.clear(); mesh = it; status = "Imported ${it.vertices.size} vertices and ${it.triangles.size} triangles." }
                    .onFailure { status = "Import failed: ${it.localizedMessage ?: "Invalid OBJ file"}" }
                busy = false
            }
        }
    }

    val saveProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val selected = mesh
        if (uri != null && selected != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = CadProjectCodec.encode(selected).getOrThrow()
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                            ?: error("Could not write the CAD project file.")
                    }
                }
                result.onSuccess { status = "CAD project saved. You can reopen it later." }
                    .onFailure { status = "Project save failed: " + (it.localizedMessage ?: "unknown error") }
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
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val output = StringBuilder()
                            val buffer = CharArray(16 * 1024)
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(output.length + count <= 16 * 1024 * 1024) { "CAD project exceeds the 16 MiB limit." }
                                output.append(buffer, 0, count)
                            }
                            output.toString()
                        } ?: error("Could not open the CAD project file.")
                        CadProjectCodec.decode(raw).getOrThrow()
                    }
                }
                result.onSuccess {
                    undo.clear()
                    mesh = it
                    modelName = it.name
                    status = "CAD project reopened successfully."
                }.onFailure { status = "Project open failed: " + (it.localizedMessage ?: "invalid project") }
                busy = false
            }
        }
    }

    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val selected = mesh
            if (selected == null) status = "Create or import a model first."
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
                                ?: error("Could not write the selected destination.")
                            content.length
                        }
                    }
                    result.onSuccess { status = "Export complete: ${selected.vertices.size} vertices, ${selected.triangles.size} faces (${it} characters)." }
                        .onFailure { status = "Export failed: ${it.localizedMessage ?: "Storage error"}" }
                    busy = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }) { Text("Back") }
            Text("CAD / 3D Studio", modifier = Modifier.padding(top = 12.dp))
        }
        Text("Local parametric mesh authoring • OBJ import • OBJ / STL / PLY export")
        OutlinedTextField(value = modelName, onValueChange = { modelName = it.take(80) }, label = { Text("Model name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Create primitive")
                Text("Dimensions: width/radius • height • depth (model units)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(a, { a = it.take(16) }, label = { Text("A") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(b, { b = it.take(16) }, label = { Text("B") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(c, { c = it.take(16) }, label = { Text("C") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { values()?.let { (x,y,z) -> applyEdit(Cad3dExport.createBox(modelName, x,y,z)) } }, enabled = !busy) { Text("Box") }
                    Button(onClick = { values()?.let { (r,h,_) -> applyEdit(Cad3dExport.createCylinder(modelName, r,h)) } }, enabled = !busy) { Text("Cylinder") }
                    Button(onClick = { values()?.let { (r,_,_) -> applyEdit(Cad3dExport.createSphere(modelName, r)) } }, enabled = !busy) { Text("Sphere") }
                }
                OutlinedButton(onClick = { openObj.launch(arrayOf("text/*", "application/octet-stream", "model/obj")) }, enabled = !busy) { Text("Import OBJ") }
                OutlinedButton(onClick = { openProject.launch(arrayOf("application/json", "text/json", "text/plain")) }, enabled = !busy) { Text("Open CAD project") }
                OutlinedButton(onClick = { saveProject.launch("${modelName.ifBlank { "shraddha_model" }}.shraddha-cad.json") }, enabled = mesh != null && !busy) { Text("Save CAD project") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. Transform selected model")
                Text("A/B/C fields act as X/Y/Z translation, scale factors, or rotation angle input.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Grid snap for Move", modifier = Modifier.padding(top = 12.dp))
                    Switch(checked = snapEnabled, onCheckedChange = { snapEnabled = it }, enabled = !busy)
                    OutlinedTextField(value = snapStep, onValueChange = { snapStep = it.take(12) }, label = { Text("Grid step") }, enabled = !busy, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { mesh?.let { applyEdit(Cad3dExport.translate(it, snapDelta(a.toDoubleOrNull() ?: Double.NaN), snapDelta(b.toDoubleOrNull() ?: Double.NaN), snapDelta(c.toDoubleOrNull() ?: Double.NaN))) } }, enabled = mesh != null && !busy) { Text("Move XYZ") }
                    OutlinedButton(onClick = { mesh?.let { applyEdit(Cad3dExport.scale(it, a.toDoubleOrNull() ?: Double.NaN, b.toDoubleOrNull() ?: Double.NaN, c.toDoubleOrNull() ?: Double.NaN)) } }, enabled = mesh != null && !busy) { Text("Scale XYZ") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf('X','Y','Z').forEach { axis ->
                        OutlinedButton(onClick = { mesh?.let { applyEdit(Cad3dExport.rotate(it, axis, a.toDoubleOrNull() ?: Double.NaN)) } }, enabled = mesh != null && !busy) { Text("Rotate $axis") }
                    }
                    OutlinedButton(onClick = { if (undo.isNotEmpty()) { mesh = undo.removeAt(undo.lastIndex); status = "Last CAD operation undone." } }, enabled = undo.isNotEmpty() && !busy) { Text("Undo") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("3. Model inspection")
                val current = mesh
                if (current == null) Text("No model loaded.")
                else {
                    CadMeshPreview(current)
                    Text("Name: ${current.name}")
                    Text("Vertices: ${current.vertices.size}")
                    Text("Triangles: ${current.triangles.size}")
                    val xs = current.vertices.map { it.x }; val ys = current.vertices.map { it.y }; val zs = current.vertices.map { it.z }
                    Text("Bounds X: ${"%.3f".format(xs.minOrNull())} … ${"%.3f".format(xs.maxOrNull())}")
                    Text("Bounds Y: ${"%.3f".format(ys.minOrNull())} … ${"%.3f".format(ys.maxOrNull())}")
                    Text("Bounds Z: ${"%.3f".format(zs.minOrNull())} … ${"%.3f".format(zs.maxOrNull())}")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("4. Export")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CadExportFormat.values().forEach { format ->
                        if (pendingFormat == format) Button(onClick = { pendingFormat = format }, enabled = !busy) { Text(format.extension.uppercase()) }
                        else OutlinedButton(onClick = { pendingFormat = format }, enabled = !busy) { Text(format.extension.uppercase()) }
                    }
                }
                Button(onClick = { saveExport.launch("${modelName.ifBlank { "shraddha_model" }}.${pendingFormat.extension}") }, enabled = mesh != null && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Export ${pendingFormat.extension.uppercase()}")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { saveProject.launch(modelName.ifBlank { "shraddha_model" } + ".shraddha-cad.json") }, enabled = mesh != null && !busy, modifier = Modifier.weight(1f)) {
                        Text("Save project")
                    }
                    OutlinedButton(onClick = { openProject.launch(arrayOf("application/json", "text/*")) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text("Open project")
                    }
                }
            }
        }
        if (busy) CircularProgressIndicator()
        Text(status)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CadMeshPreview(mesh: CadMesh) {
    Canvas(Modifier.fillMaxWidth().height(240.dp)) {
        if (mesh.vertices.isEmpty()) return@Canvas
        val projected = mesh.vertices.map { vertex ->
            Offset((vertex.x - vertex.z).toFloat() * 0.7071f, (vertex.x + vertex.z).toFloat() * 0.3535f - vertex.y.toFloat() * 0.866f)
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
        mesh.triangles.forEach { face ->
            val p1 = points[face.a]
            val p2 = points[face.b]
            val p3 = points[face.c]
            drawLine(Color(0xFF75C9FF), p1, p2, strokeWidth = 1.6f)
            drawLine(Color(0xFF75C9FF), p2, p3, strokeWidth = 1.6f)
            drawLine(Color(0xFF75C9FF), p3, p1, strokeWidth = 1.6f)
        }
    }
}
