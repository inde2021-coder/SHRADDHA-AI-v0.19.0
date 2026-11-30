package `in`.shraddha.ai.cad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CadSceneComposerTest {
    private fun box(name: String = "Box") =
        Cad3dExport.createBox(name, 2.0, 2.0, 2.0).getOrThrow()

    @Test fun combinesVisibleMeshesAndAppliesWorldTranslations() {
        val scene = CadScene(
            "Assembly",
            listOf(
                CadSceneObject("root", "Root", box(), transform = CadObjectTransform(positionX = 10.0)),
                CadSceneObject("child", "Child", box("Child mesh"), parentId = "root",
                    transform = CadObjectTransform(positionX = 3.0))
            )
        )
        val combined = CadSceneComposer.compose(scene).getOrThrow()
        assertNotNull(combined)
        assertEquals(16, combined!!.vertices.size)
        assertEquals(24, combined.triangles.size)
        assertEquals(9.0, combined.vertices.minOf { it.x }, 0.000001)
        assertEquals(14.0, combined.vertices.maxOf { it.x }, 0.000001)
    }

    @Test fun hiddenParentAlsoHidesItsChildren() {
        val mesh = box()
        val scene = CadScene("Hidden", listOf(
            CadSceneObject("root", "Root", mesh, visible = false),
            CadSceneObject("child", "Child", mesh, parentId = "root")
        ))
        assertNull(CadSceneComposer.compose(scene).getOrThrow())
    }

    @Test fun keepsMaterialAssignmentsAndOffsetsFaceIndices() {
        val mesh = box().let {
            val material = CadMaterial("Blue", 0xFF123456, 0.2, 0.4)
            it.copy(materials = listOf(material), faceMaterialIndices = List(it.triangles.size) { 0 })
        }
        val scene = CadScene("Materials", listOf(
            CadSceneObject("a", "A", mesh),
            CadSceneObject("b", "B", mesh, transform = CadObjectTransform(positionX = 4.0))
        ))
        val combined = CadSceneComposer.compose(scene).getOrThrow()!!
        assertEquals(2, combined.materials.size)
        assertEquals(24, combined.faceMaterialIndices.size)
        assertTrue(combined.faceMaterialIndices.all { it in combined.materials.indices })
        assertEquals(2, combined.materials.map { it.name }.distinct().size)
    }

    @Test fun rejectsOversizedCombinedGeometryAndInvalidScene() {
        val mesh = box()
        val many = (0 until 256).map { index ->
            val materials = if (index == 0) listOf(CadMaterial("M0"), CadMaterial("M0-extra"))
                else listOf(CadMaterial("M$index"))
            CadSceneObject("id$index", "Object $index", mesh.copy(materials = materials))
        }
        assertTrue(CadSceneComposer.compose(CadScene("Too many materials", many)).isFailure)
        assertTrue(CadSceneComposer.compose(CadScene("Invalid", listOf(
            CadSceneObject("bad", "Bad", mesh, transform = CadObjectTransform(scaleX = 0.0))
        ))).isFailure)
    }
}
