package com.Lia.assistant.ui.screens.cad

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import `in`.shraddha.ai.cad.Cad3dExport
import `in`.shraddha.ai.cad.CadExportFormat
import `in`.shraddha.ai.cad.CadMesh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CadExportScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mesh by remember { mutableStateOf<CadMesh?>(null) }
    var pendingFormat by remember { mutableStateOf(CadExportFormat.OBJ) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Import an OBJ model to begin. No model is uploaded to a server.") }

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
                    mesh = it
                    status = "Imported ${it.vertices.size} vertices and ${it.triangles.size} triangles. Review the model before exporting."
                }.onFailure {
                    status = "Import failed: ${it.localizedMessage ?: "Invalid OBJ file"}"
                }
                busy = false
            }
        }
    }

    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val selected = mesh
            if (selected == null) {
                status = "Import a model first."
            } else {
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
                            content.length()
                        }
                    }
                    result.onSuccess { status = "Export complete: ${selected.vertices.size} vertices, ${selected.triangles.size} faces (${it} characters)." }
                        .onFailure { status = "Export failed: ${it.localizedMessage ?: "Storage error"}" }
                    busy = false
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { navController.popBackStack() }) { Text("Back") }
            Text("CAD / 3D Export", modifier = Modifier.padding(top = 12.dp))
        }
        Text("Local model conversion")
        Text("OBJ import • OBJ / STL / PLY export. Geometry stays on this device.")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Import model")
                Button(onClick = { openObj.launch(arrayOf("text/*", "application/octet-stream", "model/obj")) }, enabled = !busy) {
                    Text("Choose OBJ file")
                }
                val current = mesh
                if (current != null) {
                    Text("Vertices: ${current.vertices.size}")
                    Text("Triangles: ${current.triangles.size}")
                } else {
                    Text("No model loaded.")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. Export format")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CadExportFormat.values().forEach { format ->
                        if (pendingFormat == format) {
                            Button(onClick = { pendingFormat = format }, enabled = !busy) { Text(format.extension.uppercase()) }
                        } else {
                            OutlinedButton(onClick = { pendingFormat = format }, enabled = !busy) { Text(format.extension.uppercase()) }
                        }
                    }
                }
                Button(
                    onClick = { saveExport.launch("shraddha_model.${pendingFormat.extension}") },
                    enabled = mesh != null && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Export ${pendingFormat.extension.uppercase()}") }
            }
        }
        if (busy) CircularProgressIndicator()
        Text(status)
        Spacer(Modifier.height(24.dp))
    }
}
