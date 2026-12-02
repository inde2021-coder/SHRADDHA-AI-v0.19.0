package `in`.shraddha.ai.cad

import org.json.JSONArray
import org.json.JSONObject

/** Bounded, versioned JSON project format for saving editable mesh geometry. */
object CadProjectCodec {
    private const val VERSION = 2
    private const val MAX_DOCUMENT_CHARS = 16 * 1024 * 1024
    private const val MAX_VERTICES = 250_000
    private const val MAX_TRIANGLES = 500_000

    fun encode(mesh: CadMesh): Result<String> = runCatching {
        Cad3dExport.validate(mesh).getOrThrow()
        require(mesh.vertices.size <= MAX_VERTICES && mesh.triangles.size <= MAX_TRIANGLES)
        val json = JSONObject()
            .put("schemaVersion", VERSION)
            .put("name", mesh.name)
            .put("vertices", JSONArray().apply {
                mesh.vertices.forEach { put(JSONArray().put(it.x).put(it.y).put(it.z)) }
            })
            .put("triangles", JSONArray().apply {
                mesh.triangles.forEach { put(JSONArray().put(it.a).put(it.b).put(it.c)) }
            })
            .put("materials", JSONArray().apply {
                mesh.materials.forEach { material ->
                    put(JSONObject().put("name", material.name).put("colorArgb", material.colorArgb)
                        .put("metallic", material.metallic).put("roughness", material.roughness))
                }
            })
            .put("faceMaterialIndices", JSONArray().apply {
                mesh.faceMaterialIndices.forEach { put(it) }
            })
            .toString()
        require(json.length <= MAX_DOCUMENT_CHARS) { "CAD project exceeds the 16 MiB project-file limit." }
        json
    }

    fun decode(source: String): Result<CadMesh> = runCatching {
        require(source.length in 2..MAX_DOCUMENT_CHARS) { "CAD project must be between 2 bytes and 16 MiB." }
        val json = JSONObject(source)
        val schemaVersion = json.optInt("schemaVersion")
        require(schemaVersion in 1..VERSION) { "Unsupported CAD project schema version." }
        val verticesJson = json.getJSONArray("vertices")
        val trianglesJson = json.getJSONArray("triangles")
        require(verticesJson.length() in 3..MAX_VERTICES) { "CAD project vertex count is outside the supported range." }
        require(trianglesJson.length() in 1..MAX_TRIANGLES) { "CAD project triangle count is outside the supported range." }
        val vertices = (0 until verticesJson.length()).map { index ->
            val row = verticesJson.getJSONArray(index)
            require(row.length() == 3) { "CAD vertex must contain exactly three coordinates." }
            CadVertex(row.getDouble(0), row.getDouble(1), row.getDouble(2))
        }
        val triangles = (0 until trianglesJson.length()).map { index ->
            val row = trianglesJson.getJSONArray(index)
            require(row.length() == 3) { "CAD triangle must contain exactly three indices." }
            CadTriangle(row.getInt(0), row.getInt(1), row.getInt(2))
        }
        val materials = if (schemaVersion >= 2) {
            val rows = json.optJSONArray("materials") ?: JSONArray()
            require(rows.length() <= 256) { "CAD project contains too many materials." }
            (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                CadMaterial(
                    name = row.getString("name"),
                    colorArgb = row.getLong("colorArgb"),
                    metallic = row.optDouble("metallic", 0.0),
                    roughness = row.optDouble("roughness", 0.7)
                )
            }
        } else emptyList()
        val assignments = if (schemaVersion >= 2) {
            val rows = json.optJSONArray("faceMaterialIndices") ?: JSONArray()
            require(rows.length() == 0 || rows.length() == triangles.size) {
                "CAD face material assignments must match the triangle count."
            }
            (0 until rows.length()).map { rows.getInt(it) }
        } else emptyList()
        CadMesh(json.getString("name"), vertices, triangles, materials, assignments)
            .also { Cad3dExport.validate(it).getOrThrow() }
    }
}
