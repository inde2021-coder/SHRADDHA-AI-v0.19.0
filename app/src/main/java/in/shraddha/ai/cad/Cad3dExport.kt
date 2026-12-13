package `in`.shraddha.ai.cad

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.sqrt

/** Immutable triangle mesh in model-space units. Faces contain zero-based vertex indices. */
data class CadVertex(val x: Double, val y: Double, val z: Double)
data class CadTriangle(val a: Int, val b: Int, val c: Int)
data class CadMaterial(
    val name: String,
    /** Packed ARGB color used by the viewport and material editor. */
    val colorArgb: Long = 0xFF75C9FF,
    val metallic: Double = 0.0,
    val roughness: Double = 0.7
)
data class CadMesh(
    val name: String,
    val vertices: List<CadVertex>,
    val triangles: List<CadTriangle>,
    val materials: List<CadMaterial> = emptyList(),
    /** One material index per triangle; -1 means use the default viewport material. */
    val faceMaterialIndices: List<Int> = emptyList()
)

enum class CadExportFormat(val extension: String, val mimeType: String) {
    OBJ("obj", "text/plain"),
    STL("stl", "model/stl"),
    PLY("ply", "application/octet-stream")
}

data class CadExportResult(val file: File, val format: CadExportFormat, val vertexCount: Int, val triangleCount: Int)

data class CadDimensions(val width: Double, val height: Double, val depth: Double, val centerX: Double, val centerY: Double, val centerZ: Double)

object Cad3dExport {
    private const val MAX_VERTICES = 250_000
    private const val MAX_TRIANGLES = 500_000
    private const val MAX_OUTPUT_BYTES = 64L * 1024L * 1024L
    private const val MAX_OBJ_LINE_LENGTH = 1_048_576
    private const val MAX_OBJ_LINES = 1_000_000
    private const val MAX_FACE_VERTICES = 4_096

    /** Exact axis-aligned model-space dimensions and center, suitable for a live CAD dimension readout. */
    fun measure(mesh: CadMesh): Result<CadDimensions> = runCatching {
        validate(mesh).getOrThrow()
        val minX = mesh.vertices.minOf { it.x }
        val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }
        val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }
        val maxZ = mesh.vertices.maxOf { it.z }
        CadDimensions(
            width = maxX - minX,
            height = maxY - minY,
            depth = maxZ - minZ,
            centerX = (minX + maxX) / 2.0,
            centerY = (minY + maxY) / 2.0,
            centerZ = (minZ + maxZ) / 2.0
        )
    }

    fun validate(mesh: CadMesh): Result<Unit> = runCatching {
        require(mesh.name.isNotBlank() && mesh.name.length <= 80 && mesh.name.none { it.isISOControl() }) {
            "CAD model name is invalid."
        }
        require(mesh.vertices.size in 3..MAX_VERTICES) { "CAD model must contain 3 to $MAX_VERTICES vertices." }
        require(mesh.triangles.isNotEmpty() && mesh.triangles.size <= MAX_TRIANGLES) {
            "CAD model must contain 1 to $MAX_TRIANGLES triangles."
        }
        require(mesh.materials.size <= 256) { "CAD model cannot contain more than 256 materials." }
        require(mesh.materials.map { it.name }.distinct().size == mesh.materials.size) { "CAD material names must be unique." }
        mesh.materials.forEach { material ->
            require(material.name.isNotBlank() && material.name.length <= 64 && material.name.none { it.isISOControl() }) {
                "CAD material name is invalid."
            }
            require(material.colorArgb in 0L..0xFFFFFFFFL) { "CAD material color must be an unsigned ARGB value." }
            require(material.metallic.isFinite() && material.metallic in 0.0..1.0) { "CAD metallic value must be between 0 and 1." }
            require(material.roughness.isFinite() && material.roughness in 0.0..1.0) { "CAD roughness value must be between 0 and 1." }
        }
        require(mesh.faceMaterialIndices.isEmpty() || mesh.faceMaterialIndices.size == mesh.triangles.size) {
            "CAD face material assignments must match the triangle count."
        }
        mesh.faceMaterialIndices.forEach { index ->
            require(index == -1 || index in mesh.materials.indices) { "CAD face references a missing material." }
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

    /** Parametric primitive: centered box with outward-facing triangle winding. */
    fun createBox(name: String, width: Double, height: Double, depth: Double): Result<CadMesh> = runCatching {
        requirePositiveDimension(width, "width"); requirePositiveDimension(height, "height"); requirePositiveDimension(depth, "depth")
        val x = width / 2.0; val y = height / 2.0; val z = depth / 2.0
        val vertices = listOf(
            CadVertex(-x,-y,-z), CadVertex(x,-y,-z), CadVertex(x,y,-z), CadVertex(-x,y,-z),
            CadVertex(-x,-y,z), CadVertex(x,-y,z), CadVertex(x,y,z), CadVertex(-x,y,z)
        )
        val faces = listOf(
            CadTriangle(0,2,1), CadTriangle(0,3,2), CadTriangle(4,5,6), CadTriangle(4,6,7),
            CadTriangle(0,1,5), CadTriangle(0,5,4), CadTriangle(3,7,6), CadTriangle(3,6,2),
            CadTriangle(0,4,7), CadTriangle(0,7,3), CadTriangle(1,2,6), CadTriangle(1,6,5)
        )
        CadMesh(name, vertices, faces).also { validate(it).getOrThrow() }
    }

    /** Parametric cone with a flat triangulated base. */
    fun createCone(name: String, radius: Double, height: Double, segments: Int = 32): Result<CadMesh> = runCatching {
        requirePositiveDimension(radius, "radius")
        requirePositiveDimension(height, "height")
        require(segments in 8..256) { "Cone segments must be between 8 and 256." }
        val vertices = ArrayList<CadVertex>(segments + 2)
        val half = height / 2.0
        repeat(segments) { i ->
            val angle = 2.0 * Math.PI * i / segments
            vertices += CadVertex(radius * kotlin.math.cos(angle), -half, radius * kotlin.math.sin(angle))
        }
        val apex = vertices.size
        vertices += CadVertex(0.0, half, 0.0)
        val center = vertices.size
        vertices += CadVertex(0.0, -half, 0.0)
        val faces = ArrayList<CadTriangle>(segments * 2)
        repeat(segments) { i ->
            val next = (i + 1) % segments
            faces += CadTriangle(i, next, apex)
            faces += CadTriangle(center, next, i)
        }
        CadMesh(name, vertices, faces).also { validate(it).getOrThrow() }
    }

    /** Parametric cylinder with flat triangulated caps. */
    fun createCylinder(name: String, radius: Double, height: Double, segments: Int = 32): Result<CadMesh> = runCatching {
        requirePositiveDimension(radius, "radius"); requirePositiveDimension(height, "height")
        require(segments in 8..256) { "Cylinder segments must be between 8 and 256." }
        val vertices = ArrayList<CadVertex>(segments * 2 + 2)
        val half = height / 2.0
        repeat(segments) { i ->
            val angle = 2.0 * Math.PI * i / segments
            vertices += CadVertex(radius * kotlin.math.cos(angle), -half, radius * kotlin.math.sin(angle))
        }
        repeat(segments) { i ->
            val angle = 2.0 * Math.PI * i / segments
            vertices += CadVertex(radius * kotlin.math.cos(angle), half, radius * kotlin.math.sin(angle))
        }
        val bottomCenter = vertices.size; vertices += CadVertex(0.0, -half, 0.0)
        val topCenter = vertices.size; vertices += CadVertex(0.0, half, 0.0)
        val faces = ArrayList<CadTriangle>(segments * 4)
        repeat(segments) { i ->
            val next = (i + 1) % segments
            faces += CadTriangle(i, next, segments + next)
            faces += CadTriangle(i, segments + next, segments + i)
            faces += CadTriangle(bottomCenter, next, i)
            faces += CadTriangle(topCenter, segments + i, segments + next)
        }
        CadMesh(name, vertices, faces).also { validate(it).getOrThrow() }
    }

    /** UV sphere with non-degenerate single-vertex poles. */
    fun createSphere(name: String, radius: Double, segments: Int = 24, rings: Int = 12): Result<CadMesh> = runCatching {
        requirePositiveDimension(radius, "radius")
        require(segments in 8..128 && rings in 4..64) { "Sphere segments must be 8–128 and rings 4–64." }
        val vertices = ArrayList<CadVertex>(2 + (rings - 1) * segments)
        vertices += CadVertex(0.0, radius, 0.0)
        for (ring in 1 until rings) {
            val phi = Math.PI * ring / rings
            repeat(segments) { i ->
                val theta = 2.0 * Math.PI * i / segments
                vertices += CadVertex(radius * kotlin.math.sin(phi) * kotlin.math.cos(theta), radius * kotlin.math.cos(phi), radius * kotlin.math.sin(phi) * kotlin.math.sin(theta))
            }
        }
        val bottom = vertices.size; vertices += CadVertex(0.0, -radius, 0.0)
        val faces = ArrayList<CadTriangle>(segments * (rings - 1) * 2)
        repeat(segments) { i ->
            val next = (i + 1) % segments
            faces += CadTriangle(0, 1 + i, 1 + next)
        }
        for (ring in 0 until rings - 2) {
            val first = 1 + ring * segments
            val second = first + segments
            repeat(segments) { i ->
                val next = (i + 1) % segments
                faces += CadTriangle(first + i, second + i, second + next)
                faces += CadTriangle(first + i, second + next, first + next)
            }
        }
        val lastRing = 1 + (rings - 2) * segments
        repeat(segments) { i ->
            val next = (i + 1) % segments
            faces += CadTriangle(bottom, lastRing + next, lastRing + i)
        }
        CadMesh(name, vertices, faces).also { validate(it).getOrThrow() }
    }

    fun translate(mesh: CadMesh, dx: Double, dy: Double, dz: Double): Result<CadMesh> = transform(mesh) { v ->
        CadVertex(v.x + dx, v.y + dy, v.z + dz)
    }

    fun scale(mesh: CadMesh, sx: Double, sy: Double, sz: Double): Result<CadMesh> = runCatching {
        require(listOf(sx, sy, sz).all { it.isFinite() && kotlin.math.abs(it) in 1.0e-6..1.0e6 }) {
            "Scale factors must be finite, non-zero and within the supported range."
        }
        val scaled = mesh.copy(vertices = mesh.vertices.map { CadVertex(it.x * sx, it.y * sy, it.z * sz) })
        validate(scaled).getOrThrow()
        scaled
    }

    fun rotate(mesh: CadMesh, axis: Char, degrees: Double): Result<CadMesh> = runCatching {
        require(axis.lowercaseChar() in setOf('x', 'y', 'z') && degrees.isFinite() && kotlin.math.abs(degrees) <= 360_000.0) {
            "Rotation needs X, Y or Z axis and a finite angle up to 360000 degrees."
        }
        val radians = Math.toRadians(degrees % 360.0)
        val c = kotlin.math.cos(radians); val s = kotlin.math.sin(radians)
        val rotated = mesh.copy(vertices = mesh.vertices.map { v ->
            when (axis.lowercaseChar()) {
                'x' -> CadVertex(v.x, v.y * c - v.z * s, v.y * s + v.z * c)
                'y' -> CadVertex(v.x * c + v.z * s, v.y, -v.x * s + v.z * c)
                else -> CadVertex(v.x * c - v.y * s, v.x * s + v.y * c, v.z)
            }
        })
        validate(rotated).getOrThrow()
        rotated
    }

    private fun transform(mesh: CadMesh, point: (CadVertex) -> CadVertex): Result<CadMesh> = runCatching {
        validate(mesh).getOrThrow()
        val transformed = mesh.copy(vertices = mesh.vertices.map(point))
        validate(transformed).getOrThrow()
        transformed
    }

    private fun requirePositiveDimension(value: Double, label: String) {
        require(value.isFinite() && value in 1.0e-6..1.0e6) { "CAD $label must be finite, positive and within the supported range." }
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
