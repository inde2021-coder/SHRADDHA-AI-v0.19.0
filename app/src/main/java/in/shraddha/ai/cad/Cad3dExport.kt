package `in`.shraddha.ai.cad

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.sqrt

/** Immutable triangle mesh in model-space units. Faces contain zero-based vertex indices. */
data class CadVertex(val x: Double, val y: Double, val z: Double)
data class CadTriangle(val a: Int, val b: Int, val c: Int)
data class CadMesh(val name: String, val vertices: List<CadVertex>, val triangles: List<CadTriangle>)

enum class CadExportFormat(val extension: String, val mimeType: String) {
    OBJ("obj", "text/plain"),
    STL("stl", "model/stl"),
    PLY("ply", "application/octet-stream")
}

data class CadExportResult(val file: File, val format: CadExportFormat, val vertexCount: Int, val triangleCount: Int)

object Cad3dExport {
    private const val MAX_VERTICES = 250_000
    private const val MAX_TRIANGLES = 500_000
    private const val MAX_OUTPUT_BYTES = 64L * 1024L * 1024L
    private const val MAX_OBJ_LINE_LENGTH = 1_048_576
    private const val MAX_OBJ_LINES = 1_000_000
    private const val MAX_FACE_VERTICES = 4_096

    fun validate(mesh: CadMesh): Result<Unit> = runCatching {
        require(mesh.name.isNotBlank() && mesh.name.length <= 80 && mesh.name.none { it.isISOControl() }) {
            "CAD model name is invalid."
        }
        require(mesh.vertices.size in 3..MAX_VERTICES) { "CAD model must contain 3 to $MAX_VERTICES vertices." }
        require(mesh.triangles.isNotEmpty() && mesh.triangles.size <= MAX_TRIANGLES) {
            "CAD model must contain 1 to $MAX_TRIANGLES triangles."
        }
        mesh.vertices.forEach {
            require(it.x.isFinite() && it.y.isFinite() && it.z.isFinite()) { "CAD coordinates must be finite numbers." }
            require(kotlin.math.abs(it.x) <= 1.0e9 && kotlin.math.abs(it.y) <= 1.0e9 && kotlin.math.abs(it.z) <= 1.0e9) {
                "CAD coordinate exceeds the supported model range."
            }
        }
        mesh.triangles.forEach { face ->
            require(face.a in mesh.vertices.indices && face.b in mesh.vertices.indices && face.c in mesh.vertices.indices) {
                "CAD face references a missing vertex."
            }
            require(face.a != face.b && face.b != face.c && face.a != face.c) { "CAD face has duplicate vertices." }
            val normal = normal(mesh.vertices[face.a], mesh.vertices[face.b], mesh.vertices[face.c])
            require(normal != null) { "CAD mesh contains a degenerate zero-area triangle." }
        }
    }

    /** Writes into app-private storage with an atomic rename; caller controls subsequent sharing. */
    @Synchronized
    fun export(directory: File, mesh: CadMesh, format: CadExportFormat): Result<CadExportResult> = runCatching {
        validate(mesh).getOrThrow()
        require(directory.exists() || directory.mkdirs()) { "Could not create CAD export directory." }
        require(directory.isDirectory) { "CAD export destination is not a directory." }
        val safeName = mesh.name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "_").trim('_').take(48).ifBlank { "model" }
        val uniqueName = "$safeName-${System.currentTimeMillis()}-${System.nanoTime()}"
        val target = File(directory, "$uniqueName.${format.extension}").canonicalFile
        require(target.parentFile == directory.canonicalFile) { "Invalid CAD export destination." }
        val temporary = File(directory, ".$uniqueName.${format.extension}.tmp")
        try {
            val content = when (format) {
                CadExportFormat.OBJ -> toObj(mesh)
                CadExportFormat.STL -> toAsciiStl(mesh)
                CadExportFormat.PLY -> toAsciiPly(mesh)
            }
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            require(bytes.size.toLong() <= MAX_OUTPUT_BYTES) { "CAD export exceeds the 64 MiB safety limit." }
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(target)) throw IOException("Could not finalize the CAD export file.")
            CadExportResult(target, format, mesh.vertices.size, mesh.triangles.size)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    /** Imports the geometry subset of Wavefront OBJ (v/f); normals, UVs and materials are ignored. */
    fun parseObj(source: String, modelName: String = "Imported Model"): Result<CadMesh> = runCatching {
        require(source.toByteArray(StandardCharsets.UTF_8).size <= MAX_OUTPUT_BYTES) { "OBJ source exceeds the 64 MiB safety limit." }
        val vertices = ArrayList<CadVertex>()
        val faces = ArrayList<CadTriangle>()
        source.lineSequence().forEachIndexed { lineIndex, rawLine ->
            require(lineIndex < MAX_OBJ_LINES) { "OBJ contains too many lines." }
            require(rawLine.length <= MAX_OBJ_LINE_LENGTH) { "OBJ line ${lineIndex + 1} exceeds the 1 MiB line limit." }
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            val parts = line.split(Regex("\\s+"))
            when (parts.first()) {
                "v" -> {
                    require(parts.size >= 4) { "OBJ line ${lineIndex + 1}: vertex needs x, y and z." }
                    require(vertices.size < MAX_VERTICES) { "OBJ contains too many vertices." }
                    vertices += CadVertex(parts[1].toDouble(), parts[2].toDouble(), parts[3].toDouble())
                }
                "f" -> {
                    require(parts.size >= 4) { "OBJ line ${lineIndex + 1}: face needs at least three vertices." }
                    require(parts.size - 1 <= MAX_FACE_VERTICES) { "OBJ line ${lineIndex + 1}: face has too many vertices." }
                    val indices = parts.drop(1).map { token ->
                        val rawIndex = token.substringBefore('/').toInt()
                        require(rawIndex != 0) { "OBJ indices cannot be zero." }
                        val resolved = if (rawIndex > 0) rawIndex - 1 else vertices.size + rawIndex
                        require(resolved in vertices.indices) { "OBJ line ${lineIndex + 1}: face index is outside the vertex list." }
                        resolved
                    }
                    require(faces.size.toLong() + indices.size - 2 <= MAX_TRIANGLES) { "OBJ contains too many faces." }
                    for (index in 1 until indices.lastIndex) {
                        faces += CadTriangle(indices[0], indices[index], indices[index + 1])
                    }
                }
            }
        }
        val mesh = CadMesh(modelName, vertices, faces)
        validate(mesh).getOrThrow()
        mesh
    }

    fun importObj(file: File, modelName: String = file.nameWithoutExtension): Result<CadMesh> = runCatching {
        require(file.isFile && file.length() in 1L..MAX_OUTPUT_BYTES) { "OBJ file is missing, empty or too large." }
        parseObj(file.readText(StandardCharsets.UTF_8), modelName).getOrThrow()
    }

    fun toObj(mesh: CadMesh): String {
        validate(mesh).getOrThrow()
        return buildString {
            append("# Shraddha AI CAD export\n")
            append("o ").append(mesh.name.replace(Regex("\\s+"), "_")).append('\n')
            mesh.vertices.forEach { append("v ").append(number(it.x)).append(' ').append(number(it.y)).append(' ').append(number(it.z)).append('\n') }
            mesh.triangles.forEach { append("f ").append(it.a + 1).append(' ').append(it.b + 1).append(' ').append(it.c + 1).append('\n') }
        }
    }

    fun toAsciiStl(mesh: CadMesh): String {
        validate(mesh).getOrThrow()
        val name = mesh.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)
        return buildString {
            append("solid ").append(name).append('\n')
            mesh.triangles.forEach { face ->
                val n = normal(mesh.vertices[face.a], mesh.vertices[face.b], mesh.vertices[face.c])!!
                append("  facet normal ").append(number(n.x)).append(' ').append(number(n.y)).append(' ').append(number(n.z)).append('\n')
                append("    outer loop\n")
                listOf(face.a, face.b, face.c).forEach { index ->
                    val v = mesh.vertices[index]
                    append("      vertex ").append(number(v.x)).append(' ').append(number(v.y)).append(' ').append(number(v.z)).append('\n')
                }
                append("    endloop\n  endfacet\n")
            }
            append("endsolid ").append(name).append('\n')
        }
    }

    fun toAsciiPly(mesh: CadMesh): String {
        validate(mesh).getOrThrow()
        return buildString {
            append("ply\nformat ascii 1.0\n")
            append("element vertex ").append(mesh.vertices.size).append('\n')
            append("property double x\nproperty double y\nproperty double z\n")
            append("element face ").append(mesh.triangles.size).append('\n')
            append("property list uchar int vertex_indices\nend_header\n")
            mesh.vertices.forEach { append(number(it.x)).append(' ').append(number(it.y)).append(' ').append(number(it.z)).append('\n') }
            mesh.triangles.forEach { append("3 ").append(it.a).append(' ').append(it.b).append(' ').append(it.c).append('\n') }
        }
    }

    private fun normal(a: CadVertex, b: CadVertex, c: CadVertex): CadVertex? {
        val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
        val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val length = sqrt(nx * nx + ny * ny + nz * nz)
        if (!length.isFinite() || length <= 1.0e-12) return null
        return CadVertex(nx / length, ny / length, nz / length)
    }

    private fun number(value: Double): String = String.format(Locale.US, "%.9f", value).trimEnd('0').trimEnd('.').let {
        if (it == "-0" || it.isBlank()) "0" else it
    }
}
