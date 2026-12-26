package `in`.shraddha.ai.cad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CadSceneProjectCodecTest {
    private fun box(name: String) = Cad3dExport.createBox(name, 10.0, 20.0, 30.0).getOrThrow()

    private fun scene() = CadScene(
        name = "Assembly",
        objects = listOf(
            CadSceneObject(
                id = "root", name = "Main Body", mesh = box("Body"),
                transform = CadObjectTransform(positionX = 2.5, rotationY = 45.0)
            ),
            CadSceneObject(
                id = "handle", name = "Handle", mesh = box("Handle Mesh"), parentId = "root",
                visible = true, locked = false,
                transform = CadObjectTransform(positionY = 12.0, scaleX = 0.5, scaleY = 0.5, scaleZ = 0.5)
            )
        ),
        selectedObjectId = "handle"
    )

    @Test fun sceneWithParentChildObjectsAndTransformsRoundTrips() {
        val original = scene()
        val decoded = CadSceneProjectCodec.decode(CadSceneProjectCodec.encode(original).getOrThrow()).getOrThrow()
        assertEquals(original, decoded)
    }

    @Test fun rejectsMissingParentAndDuplicateIds() {
        val valid = scene()
        assertFalse(CadSceneProjectCodec.validate(valid.copy(
            objects = listOf(valid.objects.first(), valid.objects.last().copy(parentId = "missing"))
        )).isSuccess)
        assertFalse(CadSceneProjectCodec.validate(valid.copy(
            objects = listOf(valid.objects.first(), valid.objects.last().copy(id = "root"))
        )).isSuccess)
    }

    @Test fun rejectsDirectAndIndirectParentCycles() {
        val valid = scene()
        val root = valid.objects[0]
        val child = valid.objects[1]
        assertFalse(CadSceneProjectCodec.validate(valid.copy(
            objects = listOf(root.copy(parentId = "root"), child)
        )).isSuccess)
        assertFalse(CadSceneProjectCodec.validate(valid.copy(
            objects = listOf(root.copy(parentId = "handle"), child.copy(parentId = "root"))
        )).isSuccess)
    }

    @Test fun rejectsInvalidSelectionAndZeroScale() {
        val valid = scene()
        assertFalse(CadSceneProjectCodec.validate(valid.copy(selectedObjectId = "absent")).isSuccess)
        assertFalse(CadSceneProjectCodec.validate(valid.copy(
            objects = listOf(valid.objects.first().copy(transform = CadObjectTransform(scaleX = 0.0)), valid.objects.last())
        )).isSuccess)
    }

    @Test fun rejectsUnsupportedVersionAndOversizedDocument() {
        assertTrue(CadSceneProjectCodec.decode("""{"schemaVersion":99}""").isFailure)
        assertTrue(CadSceneProjectCodec.decode("x".repeat(16 * 1024 * 1024 + 1)).isFailure)
    }
}
