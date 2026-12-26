package `in`.shraddha.ai.cad

import org.json.JSONArray
import org.json.JSONObject

data class CadObjectTransform(
    val positionX: Double = 0.0, val positionY: Double = 0.0, val positionZ: Double = 0.0,
    val rotationX: Double = 0.0, val rotationY: Double = 0.0, val rotationZ: Double = 0.0,
    val scaleX: Double = 1.0, val scaleY: Double = 1.0, val scaleZ: Double = 1.0
)

data class CadSceneObject(
    val id: String, val name: String, val mesh: CadMesh,
    val parentId: String? = null, val visible: Boolean = true, val locked: Boolean = false,
    val transform: CadObjectTransform = CadObjectTransform()
)

data class CadScene(val name: String, val objects: List<CadSceneObject>, val selectedObjectId: String? = null)

/** Validated multi-object CAD scene persistence with explicit parent/child relationships. */
object CadSceneProjectCodec {
    private const val VERSION = 1
    private const val MAX_OBJECTS = 256
    private const val MAX_DOCUMENT_CHARS = 16 * 1024 * 1024

    fun validate(scene: CadScene): Result<Unit> = runCatching {
        require(scene.name.isNotBlank() && scene.name.length <= 80 && scene.name.none { it.isISOControl() }) {
            "CAD scene name is invalid."
        }
        require(scene.objects.size <= MAX_OBJECTS) { "A CAD scene can contain at most $MAX_OBJECTS objects." }
        val ids = scene.objects.map { it.id }
        require(ids.distinct().size == ids.size) { "CAD object IDs must be unique." }
        val byId = scene.objects.associateBy { it.id }
        scene.objects.forEach { item ->
            require(item.id.isNotBlank() && item.id.length <= 64 && item.id.none { it.isISOControl() }) {
                "CAD object ID is invalid."
            }
            require(item.name.isNotBlank() && item.name.length <= 80 && item.name.none { it.isISOControl() }) {
                "CAD object name is invalid."
            }
            require(item.parentId == null || item.parentId in byId) { "CAD object parent does not exist." }
            require(item.parentId != item.id) { "A CAD object cannot be its own parent." }
            Cad3dExport.validate(item.mesh).getOrThrow()
            val t = item.transform
            val values = listOf(t.positionX, t.positionY, t.positionZ, t.rotationX, t.rotationY, t.rotationZ,
                t.scaleX, t.scaleY, t.scaleZ)
            require(values.all { it.isFinite() && kotlin.math.abs(it) <= 1.0e9 }) {
                "CAD object transform values must be finite and within the supported range."
            }
            require(t.scaleX != 0.0 && t.scaleY != 0.0 && t.scaleZ != 0.0) {
                "CAD object scale cannot be zero."
            }
        }
        scene.objects.forEach { item ->
            val visited = HashSet<String>()
            var current: CadSceneObject? = item
            while (current != null) {
                require(visited.add(current.id)) { "CAD object hierarchy contains a parent cycle." }
                current = current.parentId?.let(byId::get)
            }
        }
        require(scene.selectedObjectId == null || scene.selectedObjectId in byId) {
            "Selected CAD object does not exist."
        }
    }

    fun encode(scene: CadScene): Result<String> = runCatching {
        validate(scene).getOrThrow()
        val json = JSONObject()
            .put("schemaVersion", VERSION)
            .put("name", scene.name)
            .put("selectedObjectId", scene.selectedObjectId)
            .put("objects", JSONArray().apply {
                scene.objects.forEach { item ->
                    val t = item.transform
                    put(JSONObject()
                        .put("id", item.id).put("name", item.name).put("parentId", item.parentId)
                        .put("visible", item.visible).put("locked", item.locked)
                        .put("mesh", CadProjectCodec.encode(item.mesh).getOrThrow())
                        .put("transform", JSONObject()
                            .put("positionX", t.positionX).put("positionY", t.positionY).put("positionZ", t.positionZ)
                            .put("rotationX", t.rotationX).put("rotationY", t.rotationY).put("rotationZ", t.rotationZ)
                            .put("scaleX", t.scaleX).put("scaleY", t.scaleY).put("scaleZ", t.scaleZ)))
                }
            }).toString()
        require(json.length <= MAX_DOCUMENT_CHARS) { "CAD scene exceeds the 16 MiB project-file limit." }
        json
    }

    fun decode(source: String): Result<CadScene> = runCatching {
        require(source.length in 2..MAX_DOCUMENT_CHARS) { "CAD scene must be between 2 bytes and 16 MiB." }
        val json = JSONObject(source)
        require(json.getInt("schemaVersion") == VERSION) { "Unsupported CAD scene schema version." }
        val rows = json.getJSONArray("objects")
        require(rows.length() <= MAX_OBJECTS) { "CAD scene contains too many objects." }
        val objects = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val t = row.optJSONObject("transform") ?: JSONObject()
            val parent = if (row.isNull("parentId")) null else row.optString("parentId").takeIf { it.isNotBlank() }
            CadSceneObject(
                id = row.getString("id"), name = row.getString("name"),
                mesh = CadProjectCodec.decode(row.getString("mesh")).getOrThrow(),
                parentId = parent, visible = row.optBoolean("visible", true), locked = row.optBoolean("locked", false),
                transform = CadObjectTransform(
                    positionX = t.optDouble("positionX", 0.0), positionY = t.optDouble("positionY", 0.0),
                    positionZ = t.optDouble("positionZ", 0.0), rotationX = t.optDouble("rotationX", 0.0),
                    rotationY = t.optDouble("rotationY", 0.0), rotationZ = t.optDouble("rotationZ", 0.0),
                    scaleX = t.optDouble("scaleX", 1.0), scaleY = t.optDouble("scaleY", 1.0),
                    scaleZ = t.optDouble("scaleZ", 1.0)
                )
            )
        }
        val selected = if (json.isNull("selectedObjectId")) null
            else json.optString("selectedObjectId").takeIf { it.isNotBlank() }
        CadScene(json.getString("name"), objects, selected).also { validate(it).getOrThrow() }
    }
}
