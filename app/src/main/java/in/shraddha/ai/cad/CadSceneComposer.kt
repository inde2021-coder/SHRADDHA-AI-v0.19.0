package `in`.shraddha.ai.cad

import kotlin.math.cos
import kotlin.math.sin

/** Flattens visible scene objects into one exportable mesh, applying inherited transforms. */
object CadSceneComposer {
    private const val MAX_VERTICES = 250_000
    private const val MAX_TRIANGLES = 500_000

    fun compose(scene: CadScene): Result<CadMesh?> = runCatching {
        CadSceneProjectCodec.validate(scene).getOrThrow()
        if (scene.objects.isEmpty()) return@runCatching null

        val byId = scene.objects.associateBy { it.id }
        fun isEffectivelyVisible(item: CadSceneObject): Boolean {
            var current: CadSceneObject? = item
            while (current != null) {
                if (!current.visible) return false
                current = current.parentId?.let(byId::get)
            }
            return true
        }

        val visible = scene.objects.filter(::isEffectivelyVisible)
        if (visible.isEmpty()) return@runCatching null
        val vertexCount = visible.sumOf { it.mesh.vertices.size }
        val triangleCount = visible.sumOf { it.mesh.triangles.size }
        val materialCount = visible.sumOf { it.mesh.materials.size }
        require(materialCount <= 256) { "Combined CAD scene exceeds 256 materials." }
        require(vertexCount in 3..MAX_VERTICES) { "Combined CAD scene exceeds $MAX_VERTICES vertices." }
        require(triangleCount in 1..MAX_TRIANGLES) { "Combined CAD scene exceeds $MAX_TRIANGLES triangles." }

        val worldCache = HashMap<String, CadObjectTransform>()
        fun worldTransform(item: CadSceneObject): CadObjectTransform {
            worldCache[item.id]?.let { return it }
            val parent = item.parentId?.let(byId::get)?.let(::worldTransform)
            val local = item.transform
            val world = if (parent == null) local else CadObjectTransform(
                positionX = parent.positionX + local.positionX,
                positionY = parent.positionY + local.positionY,
                positionZ = parent.positionZ + local.positionZ,
                rotationX = parent.rotationX + local.rotationX,
                rotationY = parent.rotationY + local.rotationY,
                rotationZ = parent.rotationZ + local.rotationZ,
                scaleX = parent.scaleX * local.scaleX,
                scaleY = parent.scaleY * local.scaleY,
                scaleZ = parent.scaleZ * local.scaleZ
            )
            worldCache[item.id] = world
            return world
        }

        val vertices = ArrayList<CadVertex>(vertexCount)
        val triangles = ArrayList<CadTriangle>(triangleCount)
        val materials = ArrayList<CadMaterial>()
        val materialIndices = ArrayList<Int>(triangleCount)
        visible.forEach { item ->
            val transform = worldTransform(item)
            val rx = Math.toRadians(transform.rotationX)
            val ry = Math.toRadians(transform.rotationY)
            val rz = Math.toRadians(transform.rotationZ)
            val cx = cos(rx); val sx = sin(rx)
            val cy = cos(ry); val sy = sin(ry)
            val cz = cos(rz); val sz = sin(rz)
            val vertexOffset = vertices.size
            val materialOffset = materials.size
            val remap = item.mesh.materials.map { material ->
                val base = material.name.take(48).ifBlank { "Material" }
                var candidate = base
                var suffix = 2
                while (materials.any { it.name == candidate }) candidate = "${base.take(42)}_${suffix++}"
                materials.add(material.copy(name = candidate))
                materials.lastIndex
            }
            item.mesh.vertices.forEach { vertex ->
                val x = vertex.x * transform.scaleX
                val y = vertex.y * transform.scaleY
                val z = vertex.z * transform.scaleZ
                // Euler order: X, then Y, then Z.
                val x1 = x
                val y1 = y * cx - z * sx
                val z1 = y * sx + z * cx
                val x2 = x1 * cy + z1 * sy
                val y2 = y1
                val z2 = -x1 * sy + z1 * cy
                val x3 = x2 * cz - y2 * sz
                val y3 = x2 * sz + y2 * cz
                val z3 = z2
                vertices.add(CadVertex(
                    x3 + transform.positionX,
                    y3 + transform.positionY,
                    z3 + transform.positionZ
                ))
            }
            item.mesh.triangles.forEachIndexed { index, face ->
                triangles.add(CadTriangle(face.a + vertexOffset, face.b + vertexOffset, face.c + vertexOffset))
                val sourceIndex = item.mesh.faceMaterialIndices.getOrNull(index) ?: -1
                materialIndices.add(if (sourceIndex < 0) -1 else remap[sourceIndex])
            }
        }
        val combined = CadMesh(
            name = scene.name.take(80).ifBlank { "CAD Scene" },
            vertices = vertices,
            triangles = triangles,
            materials = materials,
            faceMaterialIndices = materialIndices
        )
        Cad3dExport.validate(combined).getOrThrow()
        combined
    }
}
